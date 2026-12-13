package com.orderplatform.order.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.orderplatform.events.order.FulfilmentStage;
import com.orderplatform.events.order.FulfilmentUpdatedEvent;
import com.orderplatform.order.AbstractOrderIntegrationTest;
import com.orderplatform.order.dto.CreateOrderRequest;
import com.orderplatform.order.listener.FulfilmentUpdatedListener;
import com.orderplatform.order.model.Order;
import com.orderplatform.order.model.Order.OrderStatus;
import com.orderplatform.order.repository.OrderRepository;
import com.orderplatform.outbox.OutboxRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The whole life of one order inside order-service: it is created through the endpoint the gateway
 * proxies, the stock is held at once, and the fulfilment events move it to {@code COMPLETED}
 * without an administrator patching the status by hand.
 *
 * <p>The catalogue and the warehouse are stubs and the database is a real PostgreSQL, so the test
 * exercises the real transactions, the real outbox and the real status transitions. The outbox is
 * what notification-service reads, so its rows are the proof that the customer gets every status.
 */
@AutoConfigureMockMvc
@WithMockUser(username = "e2e-user")
class OrderLifecycleIntegrationTest extends AbstractOrderIntegrationTest {

    @SuppressWarnings("SpringJavaInjectionPointsAutowiringInspection")
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private FulfilmentUpdatedListener fulfilmentUpdatedListener;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private OutboxRepository outboxRepository;

    @BeforeEach
    void stubExternalServices() {
        when(inventoryClient.reserve(anyString(), anyInt(), anyString())).thenReturn(true);
        when(inventoryClient.commit(anyString())).thenReturn(true);
        when(restTemplate.getForObject(anyString(), eq(Map.class)))
                .thenReturn(Map.of("price", "10.00"));
    }

    @Test
    void orderShouldReachCompletedFromFulfilmentEvents() throws Exception {
        // Two lines of the same product: the warehouse holds one row per (order, product), so the
        // quantities have to be merged before the hold, otherwise the order claims 3 units while
        // only 2 are actually reserved.
        String orderId = createOrder(
                item("product-1", "Test Product", 2),
                item("product-1", "Test Product", 1),
                item("product-2", "Second Product", 1));

        verify(inventoryClient).reserve(eq("product-1"), eq(3), eq(orderId));
        verify(inventoryClient).reserve(eq("product-2"), eq(1), eq(orderId));
        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.RESERVED);

        // The payment gateway reports the money, the carrier reports the parcel.
        Acknowledgment acknowledgment = mock(Acknowledgment.class);
        fulfilmentUpdatedListener.onFulfilmentUpdated(event(orderId, FulfilmentStage.PAYMENT_COMPLETED), acknowledgment);
        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.PAID);

        fulfilmentUpdatedListener.onFulfilmentUpdated(event(orderId, FulfilmentStage.SHIPPED), acknowledgment);
        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.SHIPPED);

        fulfilmentUpdatedListener.onFulfilmentUpdated(event(orderId, FulfilmentStage.DELIVERED), acknowledgment);
        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.COMPLETED);

        Order completed = orderRepository.findById(orderId).orElseThrow();
        assertThat(completed.getPaidAt()).isNotNull();
        assertThat(completed.getShippedAt()).isNotNull();

        // The stock is written off exactly once, when the order becomes COMPLETED.
        verify(inventoryClient, times(1)).commit(orderId);

        // Every status went through the outbox, which is what notification-service consumes.
        assertThat(outboxRepository.findByEventId(orderId + ":STATUS:PAID")).isPresent();
        assertThat(outboxRepository.findByEventId(orderId + ":STATUS:SHIPPED")).isPresent();
        assertThat(outboxRepository.findByEventId(orderId + ":STATUS:COMPLETED")).isPresent();

        // A redelivered event is a no-op: no second write-off, no second COMPLETED notification.
        fulfilmentUpdatedListener.onFulfilmentUpdated(event(orderId, FulfilmentStage.DELIVERED), acknowledgment);
        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.COMPLETED);
        verify(inventoryClient, times(1)).commit(orderId);
        verify(acknowledgment, times(4)).acknowledge();
    }

    @Test
    void orderShouldStayShippedWhenWarehouseRefusesTheWriteOff() throws Exception {
        String orderId = createOrder(item("product-1", "Test Product", 1));
        fulfilmentUpdatedListener.onFulfilmentUpdated(event(orderId, FulfilmentStage.PAYMENT_COMPLETED), mock(Acknowledgment.class));
        fulfilmentUpdatedListener.onFulfilmentUpdated(event(orderId, FulfilmentStage.SHIPPED), mock(Acknowledgment.class));
        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.SHIPPED);

        when(inventoryClient.commit(orderId)).thenReturn(false);
        Acknowledgment acknowledgment = mock(Acknowledgment.class);

        // The failure is not swallowed: the record is retried and, if the warehouse stays down,
        // parked on the dead letter topic. Marking the order COMPLETED would leave the stock held.
        assertThatThrownBy(() -> fulfilmentUpdatedListener
                .onFulfilmentUpdated(event(orderId, FulfilmentStage.DELIVERED), acknowledgment))
                .isInstanceOf(IllegalStateException.class);

        assertThat(statusOf(orderId)).isEqualTo(OrderStatus.SHIPPED);
        assertThat(outboxRepository.findByEventId(orderId + ":STATUS:COMPLETED")).isEmpty();
        // The offset must not move for an event that was not applied.
        verify(acknowledgment, never()).acknowledge();
    }

    private String createOrder(CreateOrderRequest.OrderItemRequest... items) throws Exception {
        CreateOrderRequest request = CreateOrderRequest.builder()
                .userId("e2e-user")
                .items(List.of(items))
                .build();

        MvcResult result = mockMvc.perform(post("/api/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("RESERVED"))
                .andReturn();

        return objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asText();
    }

    private static CreateOrderRequest.OrderItemRequest item(String productId, String name, int quantity) {
        return CreateOrderRequest.OrderItemRequest.builder()
                .productId(productId)
                .productName(name)
                .quantity(quantity)
                .build();
    }

    private static FulfilmentUpdatedEvent event(String orderId, FulfilmentStage stage) {
        return FulfilmentUpdatedEvent.newBuilder()
                .setOrderId(orderId)
                .setUserId("e2e-user")
                .setOrderNumber("ORD-E2E")
                .setStage(stage)
                .build();
    }

    private OrderStatus statusOf(String orderId) {
        return orderRepository.findById(orderId).orElseThrow().getStatus();
    }
}
