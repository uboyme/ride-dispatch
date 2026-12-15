package com.caojie.ridedispatch.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.caojie.ridedispatch.common.BizException;
import com.caojie.ridedispatch.common.ErrorCode;
import com.caojie.ridedispatch.config.RideDispatchProperties;
import com.caojie.ridedispatch.dto.CreateDriverRequest;
import com.caojie.ridedispatch.entity.Driver;
import com.caojie.ridedispatch.enums.DriverStatus;
import com.caojie.ridedispatch.enums.ServiceType;
import com.caojie.ridedispatch.mapper.DriverMapper;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
@RequiredArgsConstructor
public class DriverService {
    /*
     * 上报位置用的 Lua 脚本：记位置 + 记心跳 + 只在司机已经在 GEO 里时更新 GEO，一次往返完成。
     *
     * KEYS（要操作的 Redis key）：
     *   KEYS[1]  GEO key，如 driver:geo:1      派单用的空闲司机名单（按服务类型分开）
     *   KEYS[2]  driver:pos                    所有司机的最新位置（Hash，地图用）
     *   KEYS[3]  driver:heartbeat              所有司机最后一次上报的时间（ZSet，心跳检测用）
     *
     * ARGV（参数）：
     *   ARGV[1]  经度 lng
     *   ARGV[2]  纬度 lat
     *   ARGV[3]  司机 ID（三个结构里的成员名都用它）
     *   ARGV[4]  当前时间，毫秒时间戳（心跳 ZSet 的分数）
     *
     * 三条命令：
     *   HSET    driver:pos 司机ID "lng,lat"         不管什么状态都记位置
     *   ZADD    driver:heartbeat 时间戳 司机ID       不管什么状态都记心跳
     *   GEOADD  GEO key XX CH lng lat 司机ID         XX：司机不在 GEO 里就什么都不做（只更新、不新增）；
     *                                              CH：返回位置真的变了的成员数
     *
     * 返回值：GEOADD 的结果。1 = 司机在 GEO 里（空闲）且位置更新了；0 = 不在 GEO 里（忙碌 / 离线），或位置没变
     */
    private static final RedisScript<Long> REPORT_AND_GEO_UPDATE_IF_PRESENT = RedisScript.of(
            "redis.call('HSET', KEYS[2], ARGV[3], ARGV[1] .. ',' .. ARGV[2]) " +
                    "redis.call('ZADD', KEYS[3], ARGV[4], ARGV[3]) " +
                    "return redis.call('GEOADD', KEYS[1], 'XX', 'CH', ARGV[1], ARGV[2], ARGV[3])", Long.class);

    // 司机最后一次上报位置的时间：member = 司机 ID，score = 毫秒时间戳。
    // 用 ZSet 是因为它按分数排好了序，ZRANGEBYSCORE 0 ~ (现在 - 5 分钟) 一条命令就能找出所有"5 分钟没上报"的司机
    public static final String HEARTBEAT_KEY = "driver:heartbeat";

    // 所有司机的最新位置（地图用）：field = 司机 ID，value = "lng,lat"
    public static final String POSITION_KEY = "driver:pos";

    private final DriverMapper driverMapper;
    private final StringRedisTemplate redis;
    private final RideDispatchProperties properties;
    private final MeterRegistry meterRegistry;
    private final ApplicationEventPublisher eventPublisher;
    private final DriverStatusCache statusCache;

    // 司机的服务类型几乎不会变，第一次查 MySQL 后记在内存里，以后直接用
    private final Map<Long, ServiceType> serviceTypeCache = new ConcurrentHashMap<>();

    // 新增司机：状态固定为离线，必须走上线流程才能接单
    public Driver create(CreateDriverRequest req) {
        Driver driver = new Driver();
        driver.setName(req.name());
        driver.setPhone(req.phone());
        driver.setCarPlate(req.carPlate());
        driver.setCarModel(req.carModel());
        driver.setCarColor(req.carColor());
        driver.setServiceType(req.serviceType());
        driver.setStatus(DriverStatus.OFFLINE);
        try {
            driverMapper.insert(driver);
        } catch (DuplicateKeyException e) {
            throw new BizException(ErrorCode.PHONE_ALREADY_REGISTERED);
        }
        return driver;
    }

    // 查询司机
    public Driver get(Long id) {
        Driver driver = driverMapper.selectById(id);
        if (driver == null) throw new BizException(ErrorCode.DRIVER_NOT_FOUND);
        return driver;
    }
    // 上线：离线 → 空闲，再写入 GEO
    public void online(Long driverId, double lng, double lat) {
        Driver driver = driverMapper.selectById(driverId);
        if (driver == null) throw new BizException(ErrorCode.DRIVER_NOT_FOUND);

        int rows = driverMapper.update(null, new LambdaUpdateWrapper<Driver>()
                .set(Driver::getStatus, DriverStatus.AVAILABLE)
                .eq(Driver::getId, driverId)
                .eq(Driver::getStatus, DriverStatus.OFFLINE));
        if (rows == 0) throw new BizException(ErrorCode.DRIVER_STATUS_CONFLICT, "当前状态不能上线");
        eventPublisher.publishEvent(new DriverStatusChangedEvent(driverId));

        // 先记位置和心跳，再进 GEO：对账任务把"在 GEO 里却没有心跳记录"的司机当作孤儿移除，
        // 所以必须保证任何时刻在 GEO 里的正常司机都已经有心跳
        savePosition(driverId, lng, lat);
        redis.opsForGeo().add(properties.geoKey(driver.getServiceType()),
                new Point(lng, lat), driverId.toString());
        serviceTypeCache.put(driverId, driver.getServiceType());   // 上线时顺便记住，之后的上报直接走快路径
    }
    // 上报位置：快路径只发一条 Redis 命令；判断不了时走慢路径，按 v1 原逻辑查 MySQL
    public void reportLocation(Long driverId, double lng, double lat) {
        // 快路径：知道服务类型，并且司机在 GEO 里（= 空闲），位置更新成功就结束
        ServiceType type = serviceTypeCache.get(driverId);
        if (type == null) {
            savePosition(driverId, lng, lat);   // 不知道服务类型就跑不了脚本（不知道写哪个 GEO），单独记位置
        } else if (reportAndGeoUpdateIfPresent(properties.geoKey(type), driverId, lng, lat)) {
            meterRegistry.counter("ride.location.report", "path", "fast").increment();
            return;
        }

        // 缓存路径：Redis 里记着状态，就不用查 MySQL（忙碌司机行程中的上报基本都走这里）
        if (type != null) {
            DriverStatus cached = statusCache.get(driverId);
            if (cached != null) {
                meterRegistry.counter("ride.location.report", "path", "cached").increment();
                if (cached == DriverStatus.AVAILABLE) {
                    // 空闲但不在 GEO 里（刚完成订单、位置没变等），加回去
                    redis.opsForGeo().add(properties.geoKey(type), new Point(lng, lat), driverId.toString());
                }
                return;
            }
        }

        // 慢路径：第一次上报 / 已派单、服务中、离线 / Redis 丢了数据 / 位置没变
        meterRegistry.counter("ride.location.report", "path", "slow").increment();
        Driver driver = driverMapper.selectById(driverId);
        if (driver == null) return;
        serviceTypeCache.put(driverId, driver.getServiceType());
        statusCache.put(driverId, driver.getStatus());
        if (driver.getStatus() != DriverStatus.AVAILABLE) return;

        redis.opsForGeo().add(properties.geoKey(driver.getServiceType()),
                new Point(lng, lat), driverId.toString());
    }
    // 下线：空闲 → 离线，再从 GEO 移除
    public void offline(Long driverId) {
        Driver driver = driverMapper.selectById(driverId);
        if (driver == null) throw new BizException(ErrorCode.DRIVER_NOT_FOUND);

        int rows = driverMapper.update(null, new LambdaUpdateWrapper<Driver>()
                .set(Driver::getStatus, DriverStatus.OFFLINE)
                .eq(Driver::getId, driverId)
                .eq(Driver::getStatus, DriverStatus.AVAILABLE));
        if (rows == 0) throw new BizException(ErrorCode.DRIVER_STATUS_CONFLICT, "当前状态不能下线");
        eventPublisher.publishEvent(new DriverStatusChangedEvent(driverId));
        redis.opsForGeo().remove(properties.geoKey(driver.getServiceType()), driverId.toString());
        redis.opsForHash().delete(POSITION_KEY, driverId.toString());
        redis.opsForZSet().remove(HEARTBEAT_KEY, driverId.toString());
    }

    // 记位置，并且只在司机已经在 GEO 里（= 空闲）时更新 GEO；返回 true 表示 GEO 更新成功
    private boolean reportAndGeoUpdateIfPresent(String geoKey, Long driverId, double lng, double lat) {
        Long changed = redis.execute(REPORT_AND_GEO_UPDATE_IF_PRESENT, List.of(geoKey, POSITION_KEY, HEARTBEAT_KEY),
                Double.toString(lng), Double.toString(lat), driverId.toString(),
                Long.toString(System.currentTimeMillis()));
        return changed != null && changed > 0;
    }

    private void savePosition(Long driverId, double lng, double lat) {
        redis.opsForHash().put(POSITION_KEY, driverId.toString(), lng + "," + lat);
        redis.opsForZSet().add(HEARTBEAT_KEY, driverId.toString(), System.currentTimeMillis());
    }

}
