package com.orderplatform.order.service;

import com.orderplatform.order.client.InventoryClient;
import com.orderplatform.order.model.OrderItem;
import com.orderplatform.order.model.PendingRelease;
import com.orderplatform.order.repository.PendingReleaseRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The defect this guards: a release that failed while the warehouse was down stayed in the log,
 * the order was cancelled, and the stock was never given back.
 */
@ExtendWith(MockitoExtension.class)
class StockReleaseServiceTest {

    @Mock
    private InventoryClient inventoryClient;

    @Mock
    private PendingReleaseStore pendingReleaseStore;

    @Mock
    private PendingReleaseRepository pendingReleaseRepository;

    @InjectMocks
    private StockReleaseService service;

    private static OrderItem item(String productId, int quantity) {
        return OrderItem.builder().productId(productId).productName("Item")
                .quantity(quantity).price(java.math.BigDecimal.ZERO).build();
    }

    private static PendingRelease pending(String id, String productId, int quantity, int attempts) {
        return PendingRelease.builder()
                .id(id)
                .orderId("order-1")
                .productId(productId)
                .quantity(quantity)
                .attempts(attempts)
                .nextAttemptAt(LocalDateTime.now().minusSeconds(1))
                .createdAt(LocalDateTime.now().minusMinutes(5))
                .build();
    }

    @Test
    void shouldReportASuccessfulRelease() {
        when(inventoryClient.release("product-1", 2, "order-1")).thenReturn(true);

        assertThat(service.release("order-1", "product-1", 2)).isTrue();
        verify(pendingReleaseStore, never()).remember(anyString(), anyString(), anyInt());
    }

    @Test
    void shouldRememberAReleaseTheWarehouseRefused() {
        when(inventoryClient.release("product-1", 2, "order-1")).thenReturn(false);

        assertThat(service.release("order-1", "product-1", 2)).isFalse();
        verify(pendingReleaseStore).remember("order-1", "product-1", 2);
    }

    @Test
    void shouldRememberAReleaseThatThrew() {
        when(inventoryClient.release(anyString(), anyInt(), anyString()))
                .thenThrow(new IllegalStateException("warehouse down"));

        assertThat(service.release("order-1", "product-1", 2)).isFalse();
        verify(pendingReleaseStore).remember("order-1", "product-1", 2);
    }

    /** One failing position must not stop the others from being given back. */
    @Test
    void shouldReleaseEveryItemAndRememberTheFailures() {
        when(inventoryClient.release("product-1", 2, "order-1")).thenReturn(true);
        when(inventoryClient.release("product-2", 3, "order-1")).thenReturn(false);

        service.releaseAll("order-1", List.of(item("product-1", 2), item("product-2", 3)));

        verify(pendingReleaseStore, never()).remember("order-1", "product-1", 2);
        verify(pendingReleaseStore).remember("order-1", "product-2", 3);
    }

    @Test
    void shouldDropTheSavedReleaseOnceTheWarehouseConfirms() {
        PendingRelease release = pending("release-1", "product-1", 2, 3);
        when(pendingReleaseRepository.findTop50ByNextAttemptAtBeforeOrderByNextAttemptAtAsc(any()))
                .thenReturn(List.of(release));
        when(inventoryClient.release("product-1", 2, "order-1")).thenReturn(true);

        assertThat(service.retryPending()).isEqualTo(1);
        verify(pendingReleaseStore).forget("release-1");
        verify(pendingReleaseStore, never()).reschedule(any());
    }

    @Test
    void shouldRescheduleAReleaseThatStillFails() {
        PendingRelease release = pending("release-1", "product-1", 2, 3);
        when(pendingReleaseRepository.findTop50ByNextAttemptAtBeforeOrderByNextAttemptAtAsc(any()))
                .thenReturn(List.of(release));
        when(inventoryClient.release(anyString(), anyInt(), anyString())).thenReturn(false);

        assertThat(service.retryPending()).isZero();
        verify(pendingReleaseStore).reschedule(release);
        verify(pendingReleaseStore, never()).forget(anyString());
    }

    @Test
    void shouldDoNothingWhenNothingIsDue() {
        when(pendingReleaseRepository.findTop50ByNextAttemptAtBeforeOrderByNextAttemptAtAsc(any()))
                .thenReturn(List.of());

        assertThat(service.retryPending()).isZero();
        verify(inventoryClient, never()).release(anyString(), anyInt(), anyString());
    }
}
