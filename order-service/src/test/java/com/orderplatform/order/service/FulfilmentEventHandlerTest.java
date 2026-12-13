package com.orderplatform.order.service;

import com.orderplatform.events.order.FulfilmentStage;
import com.orderplatform.events.order.FulfilmentUpdatedEvent;
import com.orderplatform.order.client.InventoryClient;
import com.orderplatform.order.model.Order;
import com.orderplatform.order.model.OrderItem;
import com.orderplatform.order.repository.OrderRepository;
import com.orderplatform.outbox.OutboxService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * An order used to stop at RESERVED and wait for a manager to patch its status. The fulfilment
 * stages now arrive as events and the order follows them on its own.
 */
@ExtendWith(MockitoExtension.class)
class FulfilmentEventHandlerTest {

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private InventoryClient inventoryClient;

    @Mock
    private OutboxService outboxService;

    @InjectMocks
    private FulfilmentEventHandler handler;

    private static Order order(Order.OrderStatus status) {
        return Order.builder()
                .id("order-1")
                .userId("user-1")
                .orderNumber("ORD-ABC12345")
                .status(status)
                .totalAmount(new BigDecimal("20.00"))
                .items(List.of(OrderItem.builder()
                        .productId("product-1")
                        .productName("Item")
                        .quantity(2)
                        .price(new BigDecimal("10.00"))
                        .build()))
                .build();
    }

    private static FulfilmentUpdatedEvent event(FulfilmentStage stage) {
        return FulfilmentUpdatedEvent.newBuilder()
                .setOrderId("order-1")
                .setUserId("user-1")
                .setOrderNumber("ORD-ABC12345")
                .setStage(stage)
                .build();
    }

    @Test
    void shouldMarkTheOrderPaid() {
        Order order = order(Order.OrderStatus.RESERVED);
        when(orderRepository.findByIdForUpdate("order-1")).thenReturn(Optional.of(order));

        handler.onFulfilmentUpdated(event(FulfilmentStage.PAYMENT_COMPLETED));

        assertThat(order.getStatus()).isEqualTo(Order.OrderStatus.PAID);
        assertThat(order.getPaidAt()).isNotNull();
        verify(outboxService).append(eq("order.status-changed"), eq("order-1"), anyString(), any());
    }

    @Test
    void shouldMarkTheOrderShipped() {
        Order order = order(Order.OrderStatus.PAID);
        when(orderRepository.findByIdForUpdate("order-1")).thenReturn(Optional.of(order));

        handler.onFulfilmentUpdated(event(FulfilmentStage.SHIPPED));

        assertThat(order.getStatus()).isEqualTo(Order.OrderStatus.SHIPPED);
        assertThat(order.getShippedAt()).isNotNull();
    }

    /**
     * The last stage is where the stock is written off. Without it the goods stay reserved even
     * though they shipped, which is the defect the manual PATCH path already guarded against.
     */
    @Test
    void shouldCompleteTheOrderAndWriteTheStockOff() {
        Order order = order(Order.OrderStatus.SHIPPED);
        when(orderRepository.findByIdForUpdate("order-1")).thenReturn(Optional.of(order));
        when(inventoryClient.commit("order-1")).thenReturn(true);

        handler.onFulfilmentUpdated(event(FulfilmentStage.DELIVERED));

        assertThat(order.getStatus()).isEqualTo(Order.OrderStatus.COMPLETED);
        verify(inventoryClient).commit("order-1");
    }

    @Test
    void shouldNotCompleteWhenTheWriteOffIsRejected() {
        Order order = order(Order.OrderStatus.SHIPPED);
        when(orderRepository.findByIdForUpdate("order-1")).thenReturn(Optional.of(order));
        when(inventoryClient.commit("order-1")).thenReturn(false);

        assertThatThrownBy(() -> handler.onFulfilmentUpdated(event(FulfilmentStage.DELIVERED)))
                .isInstanceOf(IllegalStateException.class);

        assertThat(order.getStatus()).isEqualTo(Order.OrderStatus.SHIPPED);
        verify(outboxService, never()).append(anyString(), anyString(), anyString(), any());
    }

    /**
     * The event is the state of the world: a DELIVERED event means the parcel was paid and shipped
     * too, so the order catches up instead of being stuck waiting for events that will not come.
     */
    @Test
    void shouldWalkTheOrderThroughTheMissedStages() {
        Order order = order(Order.OrderStatus.RESERVED);
        when(orderRepository.findByIdForUpdate("order-1")).thenReturn(Optional.of(order));
        when(inventoryClient.commit("order-1")).thenReturn(true);

        handler.onFulfilmentUpdated(event(FulfilmentStage.DELIVERED));

        assertThat(order.getStatus()).isEqualTo(Order.OrderStatus.COMPLETED);
        // Each skipped status is still published, so the notifications are not silently lost
        verify(outboxService, times(3))
                .append(eq("order.status-changed"), eq("order-1"), anyString(), any());
    }

    @Test
    void shouldIgnoreAStageTheOrderAlreadyReached() {
        Order order = order(Order.OrderStatus.SHIPPED);
        when(orderRepository.findByIdForUpdate("order-1")).thenReturn(Optional.of(order));

        handler.onFulfilmentUpdated(event(FulfilmentStage.PAYMENT_COMPLETED));

        assertThat(order.getStatus()).isEqualTo(Order.OrderStatus.SHIPPED);
        verify(outboxService, never()).append(anyString(), anyString(), anyString(), any());
    }

    @Test
    void shouldNotTouchATerminalOrder() {
        Order order = order(Order.OrderStatus.CANCELLED);
        when(orderRepository.findByIdForUpdate("order-1")).thenReturn(Optional.of(order));

        handler.onFulfilmentUpdated(event(FulfilmentStage.DELIVERED));

        assertThat(order.getStatus()).isEqualTo(Order.OrderStatus.CANCELLED);
        verify(inventoryClient, never()).commit(anyString());
    }

    /**
     * A paid order that never held its stock is a broken saga. Advancing it would hide the missing
     * reservation: the order would complete and the goods would never have been reserved at all.
     */
    @Test
    void shouldRefuseToAdvanceAnOrderThatNeverReservedItsStock() {
        Order order = order(Order.OrderStatus.NEW);
        when(orderRepository.findByIdForUpdate("order-1")).thenReturn(Optional.of(order));

        handler.onFulfilmentUpdated(event(FulfilmentStage.PAYMENT_COMPLETED));

        assertThat(order.getStatus()).isEqualTo(Order.OrderStatus.NEW);
        verify(outboxService, never()).append(anyString(), anyString(), anyString(), any());
    }

    @Test
    void shouldDropTheEventOfAnUnknownOrder() {
        when(orderRepository.findByIdForUpdate("order-1")).thenReturn(Optional.empty());

        handler.onFulfilmentUpdated(event(FulfilmentStage.PAYMENT_COMPLETED));

        verify(outboxService, never()).append(anyString(), anyString(), anyString(), any());
    }

    @Test
    void shouldPublishTheStatusItApplied() {
        Order order = order(Order.OrderStatus.RESERVED);
        when(orderRepository.findByIdForUpdate("order-1")).thenReturn(Optional.of(order));

        handler.onFulfilmentUpdated(event(FulfilmentStage.PAYMENT_COMPLETED));

        ArgumentCaptor<com.orderplatform.events.order.OrderStatusChangedEvent> captor =
                ArgumentCaptor.forClass(com.orderplatform.events.order.OrderStatusChangedEvent.class);
        verify(outboxService).append(anyString(), anyString(), anyString(), captor.capture());
        assertThat(captor.getValue().getStatus()).isEqualTo("PAID");
    }
}
