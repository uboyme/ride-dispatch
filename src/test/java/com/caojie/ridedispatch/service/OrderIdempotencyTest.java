package com.caojie.ridedispatch.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.caojie.ridedispatch.dto.CreateOrderRequest;
import com.caojie.ridedispatch.entity.RideOrder;
import com.caojie.ridedispatch.enums.ServiceType;
import com.caojie.ridedispatch.mapper.RideOrderMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OrderIdempotencyTest {

    private static final long PASSENGER = 999_100L;
    private static final String REQUEST_ID = "test-idempotency-1";

    @Autowired private OrderService orderService;
    @Autowired private RideOrderMapper orderMapper;

    // 起终点放在上海：附近没有模拟司机，订单会停在待派单，不会真的占用某个司机
    private final CreateOrderRequest req = new CreateOrderRequest(ServiceType.EXPRESS,
            new BigDecimal("121.473701"), new BigDecimal("31.230416"), "测试起点",
            new BigDecimal("121.499718"), new BigDecimal("31.239703"), "测试终点");

    @Test
    void repeatedRequestReturnsSameOrder() {
        RideOrder first = orderService.create(PASSENGER, req, new BigDecimal("38"), REQUEST_ID);
        RideOrder second = orderService.create(PASSENGER, req, new BigDecimal("38"), REQUEST_ID);
        assertThat(second.getId()).isEqualTo(first.getId());
        assertThat(countByRequestId()).isEqualTo(1);
    }

    @Test
    void tenConcurrentRequestsCreateOneOrder() throws Exception {
        int n = 10;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Long>> results = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            results.add(pool.submit(() -> {
                start.await();   // 所有线程都在这里等，同一时刻放行，尽量制造真实的并发冲突
                return orderService.create(PASSENGER, req, new BigDecimal("38"), REQUEST_ID).getId();
            }));
        }
        start.countDown();

        Set<Long> orderIds = new HashSet<>();
        for (Future<Long> f : results) {
            orderIds.add(f.get());   // 任何一个线程抛异常，这里都会失败：10 个都必须成功
        }
        pool.shutdown();

        System.out.println("10 个并发请求拿到的订单 id：" + orderIds);
        assertThat(orderIds).hasSize(1);          // 拿到的都是同一单
        assertThat(countByRequestId()).isEqualTo(1);   // 数据库里也只有一单
    }

    private long countByRequestId() {
        return orderMapper.selectCount(new LambdaQueryWrapper<RideOrder>()
                .eq(RideOrder::getPassengerId, PASSENGER)
                .eq(RideOrder::getRequestId, REQUEST_ID));
    }

    @AfterEach
    void cleanUp() {
        orderMapper.delete(new LambdaQueryWrapper<RideOrder>().eq(RideOrder::getPassengerId, PASSENGER));
    }
}
