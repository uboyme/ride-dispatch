package com.caojie.ridedispatch.map;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.caojie.ridedispatch.entity.Driver;
import com.caojie.ridedispatch.entity.RideOrder;
import com.caojie.ridedispatch.enums.DriverStatus;
import com.caojie.ridedispatch.enums.OrderStatus;
import com.caojie.ridedispatch.mapper.DriverMapper;
import com.caojie.ridedispatch.mapper.RideOrderMapper;
import com.caojie.ridedispatch.service.DriverService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 地图快照：每秒最多生成一次，所有观看者共用。
 * 不管多少人同时看，数据库和 Redis 的压力都一样。
 */
@Service
@RequiredArgsConstructor
public class MapSnapshotService {
    private static final long MAX_AGE_MS = 1000;

    private final DriverMapper driverMapper;
    private final RideOrderMapper orderMapper;
    private final StringRedisTemplate redis;

    private volatile MapSnapshot cached;

    public MapSnapshot get() {
        MapSnapshot s = cached;
        if (s != null && System.currentTimeMillis() - s.generatedAt() < MAX_AGE_MS) return s;
        // 过期了：只让一个线程去生成，其他线程等它生成完直接用（双重检查，防止同时生成很多次）
        synchronized (this) {
            s = cached;
            if (s != null && System.currentTimeMillis() - s.generatedAt() < MAX_AGE_MS) return s;
            s = build();
            cached = s;
            return s;
        }
    }

    private MapSnapshot build() {
        // 1. 在线司机的状态：一条 SQL，只取两列
        List<Driver> online = driverMapper.selectList(new LambdaQueryWrapper<Driver>()
                .select(Driver::getId, Driver::getStatus)
                .ne(Driver::getStatus, DriverStatus.OFFLINE));

        // 2. 所有司机的最新位置：一次 HGETALL
        Map<Object, Object> positions = redis.opsForHash().entries(DriverService.POSITION_KEY);

        List<MapSnapshot.DriverDot> drivers = new ArrayList<>(online.size());
        int available = 0, dispatched = 0, inService = 0;
        for (Driver d : online) {
            switch (d.getStatus()) {
                case AVAILABLE -> available++;
                case DISPATCHED -> dispatched++;
                case IN_SERVICE -> inService++;
                default -> { }
            }
            Object pos = positions.get(d.getId().toString());
            if (pos == null) continue;   // 还没上报过位置
            String[] p = pos.toString().split(",");
            drivers.add(new MapSnapshot.DriverDot(d.getId(),
                    Double.parseDouble(p[0]), Double.parseDouble(p[1]), d.getStatus()));
        }

        // 3. 还没上车的订单（走 status 索引）
        List<RideOrder> active = orderMapper.selectList(new LambdaQueryWrapper<RideOrder>()
                .select(RideOrder::getId, RideOrder::getStatus, RideOrder::getStartLng,
                        RideOrder::getStartLat, RideOrder::getDriverId)
                .in(RideOrder::getStatus, OrderStatus.PENDING_DISPATCH, OrderStatus.DISPATCHED,
                        OrderStatus.ACCEPTED, OrderStatus.EN_ROUTE_TO_PICKUP, OrderStatus.ARRIVED));

        List<MapSnapshot.OrderDot> orders = new ArrayList<>(active.size());
        int pending = 0;
        for (RideOrder o : active) {
            if (o.getStatus() == OrderStatus.PENDING_DISPATCH) pending++;
            orders.add(new MapSnapshot.OrderDot(o.getId(), o.getStatus(),
                    o.getStartLng().doubleValue(), o.getStartLat().doubleValue(), o.getDriverId()));
        }

        return new MapSnapshot(System.currentTimeMillis(), drivers, orders,
                new MapSnapshot.Stats(online.size(), available, dispatched, inService,
                        pending, orders.size() - pending));
    }
}