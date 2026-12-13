package com.orderplatform.order.service;

import com.orderplatform.order.client.InventoryClient;
import com.orderplatform.order.dto.CreateOrderRequest;
import com.orderplatform.order.dto.OrderResponse;
import com.orderplatform.order.model.IdempotencyKey;
import com.orderplatform.order.model.Order;
import com.orderplatform.order.model.OrderItem;
import com.orderplatform.order.repository.IdempotencyKeyRepository;
import com.orderplatform.order.repository.OrderRepository;
import com.orderplatform.outbox.OutboxService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OrderServiceTest {

    @Mock
    private OrderRepository orderRepository;

    @Mock
    private IdempotencyKeyRepository idempotencyKeyRepository;

    @Mock
    private InventoryClient inventoryClient;

    @Mock
    private RestTemplate restTemplate;

    @Mock
    private OutboxService outboxService;

    /**
     * The compensation itself is covered by its own test: here it only has to be called, and the
     * real implementation would reach for the database and the warehouse.
     */
    @Mock
    private StockReleaseService stockReleaseService;

    @InjectMocks
    private OrderService orderService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(orderService, "productServiceUrl", "http://product-service:8089");
    }

    private Order sampleOrder() {
        return Order.builder()
                .id("order-1")
                .userId("user-1")
                .orderNumber("ORD-ABC12345")
                .status(Order.OrderStatus.NEW)
                .totalAmount(BigDecimal.ZERO)
                .items(List.of(OrderItem.builder()
                        .productId("product-1")
                        .productName("Test")
                        .quantity(2)
                        .price(BigDecimal.ZERO)
                        .build()))
                .build();
    }

    private Order twoItemOrder() {
        return Order.builder()
                .id("order-1")
                .userId("user-1")
                .orderNumber("ORD-ABC12345")
                .status(Order.OrderStatus.NEW)
                .totalAmount(BigDecimal.ZERO)
                .items(List.of(
                        OrderItem.builder()
                                .productId("product-1")
                                .productName("Item1")
                                .quantity(2)
                                .price(BigDecimal.ZERO)
                                .build(),
                        OrderItem.builder()
                                .productId("product-2")
                                .productName("Item2")
                                .quantity(3)
                                .price(BigDecimal.ZERO)
                                .build()
                ))
                .build();
    }

    private CreateOrderRequest sampleRequest() {
        return CreateOrderRequest.builder()
                .userId("user-1")
                .items(List.of(
                        CreateOrderRequest.OrderItemRequest.builder()
                                .productId("product-1")
                                .productName("Test Product")
                                .quantity(2)
                                .build()
                ))
                .build();
    }

    private CreateOrderRequest twoItemRequest() {
        return CreateOrderRequest.builder()
                .userId("user-1")
                .items(List.of(
                        CreateOrderRequest.OrderItemRequest.builder()
                                .productId("product-1")
                                .productName("Item1")
                                .quantity(2)
                                .build(),
                        CreateOrderRequest.OrderItemRequest.builder()
                                .productId("product-2")
                                .productName("Item2")
                                .quantity(3)
                                .build()
                ))
                .build();
    }

    @Test
    void createOrder_shouldReturnCreatedOrder() {
        when(restTemplate.getForObject(anyString(), eq(Map.class)))
                .thenReturn(Map.of("price", "10.00"));
        when(inventoryClient.reserve(eq("product-1"), eq(2), anyString())).thenReturn(true);
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        OrderResponse response = orderService.createOrder(sampleRequest());

        assertNotNull(response);
        assertEquals("user-1", response.getUserId());
        // A customer order now holds its stock on creation instead of waiting for an admin
        assertEquals("RESERVED", response.getStatus());
        assertEquals(new BigDecimal("20.00"), response.getTotalAmount());

        ArgumentCaptor<Order> captor = ArgumentCaptor.forClass(Order.class);
        verify(orderRepository, times(2)).save(captor.capture());
        Order saved = captor.getValue();
        assertEquals(new BigDecimal("20.00"), saved.getTotalAmount());
        assertEquals(new BigDecimal("10.00"), saved.getItems().get(0).getPrice());
        assertEquals(Order.OrderStatus.RESERVED, saved.getStatus());

        // The event goes to the outbox, not straight to Kafka: it must live in the same
        // transaction as the order, otherwise a broker outage loses it
        verify(outboxService, times(1)).append(eq("order.created"), anyString(), anyString(),
                any(com.orderplatform.events.order.OrderCreatedEvent.class));
    }

    /**
     * The defect this guards: the stock used to be held only through a separate admin call, so a
     * normal order stayed NEW forever and never reached RESERVED on its own.
     */
    @Test
    void createOrder_shouldReserveStockOnCreation() {
        when(restTemplate.getForObject(anyString(), eq(Map.class)))
                .thenReturn(Map.of("price", "10.00"));
        when(inventoryClient.reserve(eq("product-1"), eq(2), anyString())).thenReturn(true);
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        orderService.createOrder(sampleRequest());

        ArgumentCaptor<Order> captor = ArgumentCaptor.forClass(Order.class);
        verify(orderRepository, atLeastOnce()).save(captor.capture());
        String orderId = captor.getValue().getId();
        verify(inventoryClient).reserve("product-1", 2, orderId);
    }

    @Test
    void createOrder_shouldRejectWhenStockInsufficient() {
        when(restTemplate.getForObject(anyString(), eq(Map.class)))
                .thenReturn(Map.of("price", "10.00"));
        when(inventoryClient.reserve(anyString(), anyInt(), anyString())).thenReturn(false);
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> orderService.createOrder(sampleRequest()));

        assertTrue(ex.getMessage().contains("Insufficient inventory"));
        // Nothing was reserved, so there is nothing to compensate
        verify(stockReleaseService, never()).releaseAll(anyString(), any());
        verify(outboxService, never()).append(anyString(), anyString(), anyString(), any());
    }

    /**
     * A partly reserved order must give back what it already took: the exception rolls the order
     * back, and the stock would otherwise stay held for an order that does not exist.
     */
    @Test
    void createOrder_shouldCompensatePartiallyReservedItems() {
        when(restTemplate.getForObject(anyString(), eq(Map.class)))
                .thenReturn(Map.of("price", "10.00"));
        when(inventoryClient.reserve(eq("product-1"), eq(2), anyString())).thenReturn(true);
        when(inventoryClient.reserve(eq("product-2"), eq(3), anyString())).thenReturn(false);
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        assertThrows(IllegalArgumentException.class,
                () -> orderService.createOrder(twoItemRequest()));

        ArgumentCaptor<Order> captor = ArgumentCaptor.forClass(Order.class);
        verify(orderRepository, atLeastOnce()).save(captor.capture());
        String orderId = captor.getValue().getId();
        verify(stockReleaseService).release(orderId, "product-1", 2);
        verify(outboxService, never()).append(anyString(), anyString(), anyString(), any());
    }

    /** A failing inventory call is not a rejection by stock; it must surface as a conflict. */
    @Test
    void createOrder_shouldCompensateWhenInventoryCallFails() {
        when(restTemplate.getForObject(anyString(), eq(Map.class)))
                .thenReturn(Map.of("price", "10.00"));
        when(inventoryClient.reserve(anyString(), anyInt(), anyString()))
                .thenThrow(new ResourceAccessException("connection refused"));
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        assertThrows(IllegalStateException.class,
                () -> orderService.createOrder(sampleRequest()));

        verify(outboxService, never()).append(anyString(), anyString(), anyString(), any());
    }

    @Test
    void createOrder_shouldRejectEmptyItems() {
        CreateOrderRequest request = CreateOrderRequest.builder()
                .userId("user-1")
                .items(List.of())
                .build();

        assertThrows(IllegalArgumentException.class, () -> orderService.createOrder(request));
    }

    @Test
    void createOrder_shouldReturnConflictForDuplicateIdempotencyKey() {
        CreateOrderRequest request = sampleRequest();
        request.setIdempotencyKey("key-1");
        when(idempotencyKeyRepository.findByKey("key-1"))
                .thenReturn(Optional.of(new IdempotencyKey("key-1", "order-existing")));

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> orderService.createOrder(request));

        assertTrue(ex.getMessage().contains("key-1"));
        verify(orderRepository, never()).save(any(Order.class));
    }

    @Test
    void createOrder_shouldPersistIdempotencyKey() {
        CreateOrderRequest request = sampleRequest();
        request.setIdempotencyKey("key-1");
        when(idempotencyKeyRepository.findByKey("key-1")).thenReturn(Optional.empty());
        when(restTemplate.getForObject(anyString(), eq(Map.class)))
                .thenReturn(Map.of("price", "10.00"));
        when(inventoryClient.reserve(anyString(), anyInt(), anyString())).thenReturn(true);
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        orderService.createOrder(request);

        ArgumentCaptor<IdempotencyKey> captor = ArgumentCaptor.forClass(IdempotencyKey.class);
        verify(idempotencyKeyRepository).save(captor.capture());
        assertEquals("key-1", captor.getValue().getKey());
    }

    @Test
    void findById_shouldReturnOrder() {
        when(orderRepository.findById("order-1")).thenReturn(Optional.of(sampleOrder()));

        OrderResponse response = orderService.findById("order-1");

        assertNotNull(response);
        assertEquals("order-1", response.getId());
    }

    @Test
    void findById_shouldThrowExceptionWhenNotFound() {
        when(orderRepository.findById("999")).thenReturn(Optional.empty());

        assertThrows(RuntimeException.class, () -> orderService.findById("999"));
    }

    @Test
    void findByUserId_shouldReturnOrders() {
        when(orderRepository.findByUserId("user-1")).thenReturn(List.of(sampleOrder()));

        List<OrderResponse> result = orderService.findByUserId("user-1");

        assertEquals(1, result.size());
        assertEquals("user-1", result.get(0).getUserId());
    }

    @Test
    void reserveOrder_shouldReserveWhenInventoryAvailable() {
        Order order = sampleOrder();
        when(orderRepository.findByIdForUpdate("order-1")).thenReturn(Optional.of(order));
        when(inventoryClient.reserve(eq("product-1"), eq(2), eq("order-1"))).thenReturn(true);
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        OrderResponse response = orderService.reserveOrder("order-1");

        assertEquals("RESERVED", response.getStatus());
        verify(inventoryClient, never()).release(anyString(), anyInt(), anyString());
    }

    @Test
    void reserveOrder_shouldCancelWhenInventoryUnavailable() {
        Order order = sampleOrder();
        when(orderRepository.findByIdForUpdate("order-1")).thenReturn(Optional.of(order));
        when(inventoryClient.reserve(anyString(), anyInt(), anyString())).thenReturn(false);
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        OrderResponse response = orderService.reserveOrder("order-1");

        assertEquals("CANCELLED", response.getStatus());
    }
    @Test
    void createOrder_shouldRejectUnknownProduct() {
        when(restTemplate.getForObject(anyString(), eq(Map.class)))
                .thenThrow(new HttpClientErrorException(HttpStatus.NOT_FOUND));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> orderService.createOrder(sampleRequest()));

        assertTrue(ex.getMessage().contains("Unknown product"));
        verify(orderRepository, never()).save(any(Order.class));
    }

    @Test
    void createOrder_shouldRejectProductWithoutPrice() {
        when(restTemplate.getForObject(anyString(), eq(Map.class)))
                .thenReturn(Map.of("productId", "product-1"));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> orderService.createOrder(sampleRequest()));

        assertTrue(ex.getMessage().contains("has no price"));
        verify(orderRepository, never()).save(any(Order.class));
    }

    @Test
    void createOrder_shouldNotCreateFreeOrderForUnavailableCatalogue() {
        when(restTemplate.getForObject(anyString(), eq(Map.class)))
                .thenThrow(new ResourceAccessException("connection refused"));

        // The catalogue being down is not a client error; it must surface, not be priced at zero
        assertThrows(ResourceAccessException.class, () -> orderService.createOrder(sampleRequest()));
        verify(orderRepository, never()).save(any(Order.class));
    }

    @Test
    void reserveOrder_shouldReadOrderUnderLock() {
        Order order = sampleOrder();
        when(orderRepository.findByIdForUpdate("order-1")).thenReturn(Optional.of(order));
        when(inventoryClient.reserve(eq("product-1"), eq(2), eq("order-1"))).thenReturn(true);
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        orderService.reserveOrder("order-1");

        // The locked read is what stops two concurrent reserves from reserving twice
        verify(orderRepository).findByIdForUpdate("order-1");
        verify(orderRepository, never()).findById("order-1");
    }

    @Test
    void reserveOrder_shouldThrowWhenOrderNotFound() {
        when(orderRepository.findByIdForUpdate("999")).thenReturn(Optional.empty());

        assertThrows(RuntimeException.class, () -> orderService.reserveOrder("999"));
    }

    @Test
    void reserveOrder_shouldThrowWhenNotNewStatus() {
        Order order = sampleOrder();
        order.setStatus(Order.OrderStatus.RESERVED);
        when(orderRepository.findByIdForUpdate("order-1")).thenReturn(Optional.of(order));

        assertThrows(IllegalArgumentException.class, () -> orderService.reserveOrder("order-1"));
        verify(orderRepository, never()).save(any(Order.class));
    }

    @Test
    void reserveOrder_shouldReleaseReservedItemsOnPartialFailure() {
        Order order = twoItemOrder();

        when(orderRepository.findByIdForUpdate("order-1")).thenReturn(Optional.of(order));
        when(inventoryClient.reserve(eq("product-1"), anyInt(), anyString())).thenReturn(true);
        when(inventoryClient.reserve(eq("product-2"), anyInt(), anyString())).thenReturn(false);
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        OrderResponse response = orderService.reserveOrder("order-1");

        assertEquals("CANCELLED", response.getStatus());
        verify(stockReleaseService, times(1)).release("order-1", "product-1", 2);
        verify(stockReleaseService, never()).release("order-1", "product-2", 3);
    }

    @Test
    void reserveOrder_shouldCompensateEveryReservedItem() {
        Order order = Order.builder()
                .id("order-1")
                .userId("user-1")
                .orderNumber("ORD-ABC12345")
                .status(Order.OrderStatus.NEW)
                .totalAmount(BigDecimal.ZERO)
                .items(List.of(
                        OrderItem.builder().productId("product-1").productName("Item1")
                                .quantity(1).price(BigDecimal.ZERO).build(),
                        OrderItem.builder().productId("product-2").productName("Item2")
                                .quantity(2).price(BigDecimal.ZERO).build(),
                        OrderItem.builder().productId("product-3").productName("Item3")
                                .quantity(3).price(BigDecimal.ZERO).build()
                ))
                .build();

        when(orderRepository.findByIdForUpdate("order-1")).thenReturn(Optional.of(order));
        when(inventoryClient.reserve(eq("product-1"), anyInt(), anyString())).thenReturn(true);
        when(inventoryClient.reserve(eq("product-2"), anyInt(), anyString())).thenReturn(true);
        when(inventoryClient.reserve(eq("product-3"), anyInt(), anyString())).thenReturn(false);
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        OrderResponse response = orderService.reserveOrder("order-1");

        assertEquals("CANCELLED", response.getStatus());
        verify(stockReleaseService).release("order-1", "product-1", 1);
        verify(stockReleaseService).release("order-1", "product-2", 2);
        verify(stockReleaseService, never()).release("order-1", "product-3", 3);
    }

    /**
     * A failed compensation is not lost: the release is handed to {@link StockReleaseService},
     * which remembers it and retries. The order is still cancelled, but the stock is not leaked.
     */
    @Test
    void reserveOrder_shouldHandTheReleaseOverWhenTheWarehouseIsDown() {
        Order order = twoItemOrder();

        when(orderRepository.findByIdForUpdate("order-1")).thenReturn(Optional.of(order));
        when(inventoryClient.reserve(eq("product-1"), anyInt(), anyString())).thenReturn(true);
        when(inventoryClient.reserve(eq("product-2"), anyInt(), anyString())).thenReturn(false);
        when(stockReleaseService.release(anyString(), anyString(), anyInt())).thenReturn(false);
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        OrderResponse response = orderService.reserveOrder("order-1");

        assertEquals("CANCELLED", response.getStatus());
        // The failed release is remembered for a retry instead of being logged and forgotten
        verify(stockReleaseService).release("order-1", "product-1", 2);
    }

    @Test
    void reserveOrder_shouldCompensateWhenReserveThrows() {
        Order order = twoItemOrder();

        when(orderRepository.findByIdForUpdate("order-1")).thenReturn(Optional.of(order));
        when(inventoryClient.reserve(eq("product-1"), anyInt(), anyString())).thenReturn(true);
        when(inventoryClient.reserve(eq("product-2"), anyInt(), anyString()))
                .thenThrow(new IllegalStateException("inventory-service unavailable"));
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        OrderResponse response = orderService.reserveOrder("order-1");

        assertEquals("CANCELLED", response.getStatus());
        verify(stockReleaseService).release("order-1", "product-1", 2);
        verify(stockReleaseService, never()).release("order-1", "product-2", 3);
    }

    @Test
    void updateStatus_shouldReleaseReservationsWhenReservedOrderCancelled() {
        Order order = sampleOrder();
        order.setStatus(Order.OrderStatus.RESERVED);
        when(orderRepository.findByIdForUpdate("order-1")).thenReturn(Optional.of(order));
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        OrderResponse response = orderService.updateStatus("order-1", Order.OrderStatus.CANCELLED);

        assertEquals("CANCELLED", response.getStatus());
        verify(stockReleaseService).release("order-1", "product-1", 2);
    }

    @Test
    void updateStatus_shouldNotReleaseWhenNewOrderCancelled() {
        Order order = sampleOrder();
        when(orderRepository.findByIdForUpdate("order-1")).thenReturn(Optional.of(order));
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        OrderResponse response = orderService.updateStatus("order-1", Order.OrderStatus.CANCELLED);

        assertEquals("CANCELLED", response.getStatus());
        verify(stockReleaseService, never()).release(anyString(), anyString(), anyInt());
    }

    @Test
    void updateStatus_shouldUpdateToPaid() {
        Order order = sampleOrder();
        order.setStatus(Order.OrderStatus.RESERVED);
        when(orderRepository.findByIdForUpdate("order-1")).thenReturn(Optional.of(order));
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        OrderResponse response = orderService.updateStatus("order-1", Order.OrderStatus.PAID);

        assertEquals("PAID", response.getStatus());
        assertNotNull(order.getPaidAt());
    }

    @Test
    void updateStatus_shouldUpdateToShipped() {
        Order order = sampleOrder();
        order.setStatus(Order.OrderStatus.PAID);
        when(orderRepository.findByIdForUpdate("order-1")).thenReturn(Optional.of(order));
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        OrderResponse response = orderService.updateStatus("order-1", Order.OrderStatus.SHIPPED);

        assertEquals("SHIPPED", response.getStatus());
        assertNotNull(order.getShippedAt());
    }

    @Test
    void updateStatus_shouldReleaseReservationsWhenPaidOrderCancelled() {
        Order order = sampleOrder();
        order.setStatus(Order.OrderStatus.PAID);
        when(orderRepository.findByIdForUpdate("order-1")).thenReturn(Optional.of(order));
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        OrderResponse response = orderService.updateStatus("order-1", Order.OrderStatus.CANCELLED);

        assertEquals("CANCELLED", response.getStatus());
        // The stock is still reserved while the order is PAID, so cancelling must free it
        verify(stockReleaseService).release("order-1", "product-1", 2);
    }

    /**
     * A shipped order can no longer be cancelled: the goods left the warehouse, so there is no
     * reservation to give back - the stock would be both shipped and free.
     */
    @Test
    void updateStatus_shouldRejectCancellationOfShippedOrder() {
        Order order = sampleOrder();
        order.setStatus(Order.OrderStatus.SHIPPED);
        when(orderRepository.findByIdForUpdate("order-1")).thenReturn(Optional.of(order));

        assertThrows(IllegalArgumentException.class,
                () -> orderService.updateStatus("order-1", Order.OrderStatus.CANCELLED));
        assertEquals(Order.OrderStatus.SHIPPED, order.getStatus());
        verify(stockReleaseService, never()).release(anyString(), anyString(), anyInt());
        verify(orderRepository, never()).save(any(Order.class));
    }

    /**
     * The defect this guards: completing an order left the reservation in place, so the stock
     * stayed out of circulation although the goods had shipped.
     */
    @Test
    void updateStatus_shouldCommitStockWhenCompleted() {
        Order order = sampleOrder();
        order.setStatus(Order.OrderStatus.SHIPPED);
        when(orderRepository.findByIdForUpdate("order-1")).thenReturn(Optional.of(order));
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));
        when(inventoryClient.commit("order-1")).thenReturn(true);

        OrderResponse response = orderService.updateStatus("order-1", Order.OrderStatus.COMPLETED);

        assertEquals("COMPLETED", response.getStatus());
        verify(inventoryClient).commit("order-1");
        // A completed order gives nothing back: the goods are gone, not returned to the pool.
        verify(stockReleaseService, never()).release(anyString(), anyString(), anyInt());
    }

    /**
     * A write-off that inventory did not confirm must abort the transition: an order marked
     * COMPLETED while its reservation stays behind keeps the goods reserved for good.
     */
    @Test
    void updateStatus_shouldNotCompleteWhenCommitFails() {
        Order order = sampleOrder();
        order.setStatus(Order.OrderStatus.SHIPPED);
        when(orderRepository.findByIdForUpdate("order-1")).thenReturn(Optional.of(order));
        when(inventoryClient.commit("order-1")).thenReturn(false);

        assertThrows(IllegalStateException.class,
                () -> orderService.updateStatus("order-1", Order.OrderStatus.COMPLETED));
        assertEquals(Order.OrderStatus.SHIPPED, order.getStatus());
        verify(orderRepository, never()).save(any(Order.class));
        verify(outboxService, never()).append(anyString(), anyString(), anyString(), any());
    }

    /** Only the write-off path calls commit; the other transitions must not. */
    @Test
    void updateStatus_shouldNotCommitStockOnOtherTransitions() {
        Order order = sampleOrder();
        order.setStatus(Order.OrderStatus.PAID);
        when(orderRepository.findByIdForUpdate("order-1")).thenReturn(Optional.of(order));
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        orderService.updateStatus("order-1", Order.OrderStatus.SHIPPED);

        verify(inventoryClient, never()).commit(anyString());
    }

    @Test
    void updateStatus_shouldReadOrderUnderLock() {
        Order order = sampleOrder();
        order.setStatus(Order.OrderStatus.RESERVED);
        when(orderRepository.findByIdForUpdate("order-1")).thenReturn(Optional.of(order));
        when(orderRepository.save(any(Order.class))).thenAnswer(inv -> inv.getArgument(0));

        orderService.updateStatus("order-1", Order.OrderStatus.PAID);

        verify(orderRepository).findByIdForUpdate("order-1");
        verify(orderRepository, never()).findById("order-1");
    }

    @Test
    void updateStatus_shouldRejectSkippedState() {
        Order order = sampleOrder();
        when(orderRepository.findByIdForUpdate("order-1")).thenReturn(Optional.of(order));

        assertThrows(IllegalArgumentException.class,
                () -> orderService.updateStatus("order-1", Order.OrderStatus.SHIPPED));
        verify(orderRepository, never()).save(any(Order.class));
    }

    @Test
    void updateStatus_shouldRejectTransitionFromTerminalState() {
        Order order = sampleOrder();
        order.setStatus(Order.OrderStatus.COMPLETED);
        when(orderRepository.findByIdForUpdate("order-1")).thenReturn(Optional.of(order));

        assertThrows(IllegalArgumentException.class,
                () -> orderService.updateStatus("order-1", Order.OrderStatus.NEW));
    }

    @Test
    void updateStatus_shouldThrowWhenNotFound() {
        when(orderRepository.findByIdForUpdate("999")).thenReturn(Optional.empty());

        assertThrows(RuntimeException.class,
                () -> orderService.updateStatus("999", Order.OrderStatus.PAID));
    }
}
