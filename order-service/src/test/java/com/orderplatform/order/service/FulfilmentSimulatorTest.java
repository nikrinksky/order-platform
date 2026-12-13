package com.orderplatform.order.service;

import com.orderplatform.events.order.FulfilmentStage;
import com.orderplatform.events.order.FulfilmentUpdatedEvent;
import com.orderplatform.order.model.Order;
import com.orderplatform.order.model.Order.OrderStatus;
import com.orderplatform.order.repository.OrderRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The demo path: an order that sat in a status long enough is advanced by the simulator, which is
 * what lets the stack reach {@code COMPLETED} without anyone patching the status.
 */
@ExtendWith(MockitoExtension.class)
class FulfilmentSimulatorTest {

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private KafkaTemplate<String, Object> kafkaTemplate;

    private FulfilmentSimulator simulator;

    @BeforeEach
    void setUp() {
        simulator = new FulfilmentSimulator(orderRepository, kafkaTemplate);
        ReflectionTestUtils.setField(simulator, "stageDelayMs", 5000L);
    }

    private static Order order(String id, OrderStatus status) {
        return Order.builder()
                .id(id)
                .userId("user-1")
                .orderNumber("ORD-1")
                .status(status)
                .updatedAt(LocalDateTime.now().minusMinutes(1))
                .build();
    }

    @Test
    void shouldPublishTheNextStageForEverySettledOrder() {
        Order reserved = order("order-reserved", OrderStatus.RESERVED);
        Order paid = order("order-paid", OrderStatus.PAID);
        Order shipped = order("order-shipped", OrderStatus.SHIPPED);
        when(orderRepository.findByStatusAndUpdatedAtBefore(eq(OrderStatus.RESERVED), any()))
                .thenReturn(List.of(reserved));
        when(orderRepository.findByStatusAndUpdatedAtBefore(eq(OrderStatus.PAID), any()))
                .thenReturn(List.of(paid));
        when(orderRepository.findByStatusAndUpdatedAtBefore(eq(OrderStatus.SHIPPED), any()))
                .thenReturn(List.of(shipped));

        simulator.advanceSettledOrders();

        assertThat(publishedStageFor("order-reserved")).isEqualTo(FulfilmentStage.PAYMENT_COMPLETED);
        assertThat(publishedStageFor("order-paid")).isEqualTo(FulfilmentStage.SHIPPED);
        assertThat(publishedStageFor("order-shipped")).isEqualTo(FulfilmentStage.DELIVERED);
    }

    /** A broker outage must not stop the pass: the order keeps its status and the next one retries. */
    @Test
    void shouldSurviveAPublishFailure() {
        Order reserved = order("order-reserved", OrderStatus.RESERVED);
        when(orderRepository.findByStatusAndUpdatedAtBefore(eq(OrderStatus.RESERVED), any()))
                .thenReturn(List.of(reserved));
        when(orderRepository.findByStatusAndUpdatedAtBefore(eq(OrderStatus.PAID), any()))
                .thenReturn(List.of());
        when(orderRepository.findByStatusAndUpdatedAtBefore(eq(OrderStatus.SHIPPED), any()))
                .thenReturn(List.of());
        when(kafkaTemplate.send(anyString(), anyString(), any()))
                .thenThrow(new IllegalStateException("broker is down"));

        simulator.advanceSettledOrders();

        verify(orderRepository).findByStatusAndUpdatedAtBefore(eq(OrderStatus.SHIPPED), any());
    }

    private FulfilmentStage publishedStageFor(String orderId) {
        ArgumentCaptor<Object> event = ArgumentCaptor.forClass(Object.class);
        verify(kafkaTemplate).send(eq(FulfilmentSimulator.TOPIC_FULFILMENT), eq(orderId), event.capture());
        return ((FulfilmentUpdatedEvent) event.getValue()).getStage();
    }
}
