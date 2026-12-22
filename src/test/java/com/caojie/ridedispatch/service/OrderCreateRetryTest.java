package com.caojie.ridedispatch.service;

import com.caojie.ridedispatch.config.RideDispatchProperties;
import com.caojie.ridedispatch.dto.CreateOrderRequest;
import com.caojie.ridedispatch.entity.RideOrder;
import com.caojie.ridedispatch.enums.ServiceType;
import com.caojie.ridedispatch.mapper.DriverMapper;
import com.caojie.ridedispatch.mapper.OrderRejectMapper;
import com.caojie.ridedispatch.mapper.RideOrderMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DeadlockLoserDataAccessException;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// 下单插入时遇到死锁 / 等锁超时的重试。真实的死锁是偶发的（见 OrderIdempotencyTest），
// 这里用 Mock 固定让插入失败，每次都能走到重试那段代码。不连数据库
@ExtendWith(MockitoExtension.class)
class OrderCreateRetryTest {

    private static final long PASSENGER = 1L;
    private static final long ORDER_ID = 100L;
    private static final String REQUEST_ID = "card-1";

    @Mock private RideOrderMapper orderMapper;
    @Mock private DriverMapper driverMapper;
    @Mock private OrderRejectMapper rejectMapper;
    @Mock private DispatchService dispatchService;
    @Mock private RideDispatchProperties properties;
    @Mock private ApplicationEventPublisher eventPublisher;

    private OrderService service;
    private final RideOrder saved = new RideOrder();
    private final CreateOrderRequest req = new CreateOrderRequest(ServiceType.EXPRESS,
            new BigDecimal("121.473701"), new BigDecimal("31.230416"), "测试起点",
            new BigDecimal("121.499718"), new BigDecimal("31.239703"), "测试终点");

    @BeforeEach
    void setUp() {
        saved.setId(ORDER_ID);
        service = new OrderService(orderMapper, driverMapper, rejectMapper, dispatchService, properties, eventPublisher);
    }

    private RideOrder create() {
        return service.create(PASSENGER, req, new BigDecimal("38"), REQUEST_ID);
    }

    private static DeadlockLoserDataAccessException deadlock() {
        return new DeadlockLoserDataAccessException("Deadlock found when trying to get lock", null);
    }

    @Test
    void deadlockThenReturnsOrderCreatedByOtherRequest() {
        // 第一次按幂等键查不到；重试时别的请求已经插入成功，查到了
        when(orderMapper.selectOne(any())).thenReturn(null, saved);
        when(orderMapper.insert(any(RideOrder.class))).thenThrow(deadlock());

        assertThat(create()).isSameAs(saved);

        verify(orderMapper, times(1)).insert(any(RideOrder.class));   // 查到了就不再插入
        verify(dispatchService, never()).dispatch(anyLong());         // 那一单由插入成功的请求派，不重复派
    }

    @Test
    void lockTimeoutThenInsertsAndDispatchesOnce() {
        // 重试时仍然没有已有订单：自己插入，并且只派一次单
        when(orderMapper.insert(any(RideOrder.class)))
                .thenThrow(new CannotAcquireLockException("Lock wait timeout exceeded"))
                .thenAnswer(inv -> {
                    inv.<RideOrder>getArgument(0).setId(ORDER_ID);
                    return 1;
                });
        when(orderMapper.selectById(ORDER_ID)).thenReturn(saved);

        assertThat(create()).isSameAs(saved);

        verify(orderMapper, times(2)).insert(any(RideOrder.class));
        verify(dispatchService, times(1)).dispatch(ORDER_ID);
    }

    @Test
    void givesUpAfterOneRetry() {
        when(orderMapper.insert(any(RideOrder.class))).thenThrow(deadlock());

        assertThatThrownBy(this::create).isInstanceOf(DeadlockLoserDataAccessException.class);

        verify(orderMapper, times(2)).insert(any(RideOrder.class));   // 1 次 + 重试 1 次，不会无限重试
        verify(dispatchService, never()).dispatch(anyLong());
    }

    @Test
    void deadlockInDispatchIsNotRetried() {
        // 订单已经落库，派单时才死锁：不能重新走一遍下单
        when(orderMapper.insert(any(RideOrder.class))).thenAnswer(inv -> {
            inv.<RideOrder>getArgument(0).setId(ORDER_ID);
            return 1;
        });
        when(dispatchService.dispatch(ORDER_ID)).thenThrow(deadlock());

        assertThatThrownBy(this::create).isInstanceOf(DeadlockLoserDataAccessException.class);

        verify(orderMapper, times(1)).insert(any(RideOrder.class));
    }
}
