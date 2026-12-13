package com.orderplatform.order.service;

import com.orderplatform.order.model.PendingRelease;
import com.orderplatform.order.repository.PendingReleaseRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The store is what makes the compensation survive the rollback of the order transaction, so it is
 * checked on its own: a remembered release must be a single row per (order, product), and the
 * retry delay must grow instead of hammering a warehouse that is down.
 */
@ExtendWith(MockitoExtension.class)
class PendingReleaseStoreTest {

    @Mock
    private PendingReleaseRepository repository;

    @InjectMocks
    private PendingReleaseStore store;

    @Test
    void shouldRememberAReleaseThatWasNeverStored() {
        when(repository.findByOrderIdAndProductId("order-1", "product-1")).thenReturn(Optional.empty());

        store.remember("order-1", "product-1", 2);

        ArgumentCaptor<PendingRelease> saved = ArgumentCaptor.forClass(PendingRelease.class);
        verify(repository).save(saved.capture());
        PendingRelease release = saved.getValue();
        assertThat(release.getOrderId()).isEqualTo("order-1");
        assertThat(release.getProductId()).isEqualTo("product-1");
        assertThat(release.getQuantity()).isEqualTo(2);
        assertThat(release.getAttempts()).isZero();
        assertThat(release.getNextAttemptAt()).isNotNull();
        assertThat(release.getCreatedAt()).isNotNull();
    }

    /** A compensation retried inside the same order must not pile up duplicate rows. */
    @Test
    void shouldUpdateTheStoredReleaseInsteadOfAddingASecondRow() {
        PendingRelease existing = PendingRelease.builder()
                .id("release-1")
                .orderId("order-1")
                .productId("product-1")
                .quantity(1)
                .attempts(4)
                .nextAttemptAt(LocalDateTime.now().plusMinutes(5))
                .createdAt(LocalDateTime.now().minusMinutes(10))
                .build();
        when(repository.findByOrderIdAndProductId("order-1", "product-1")).thenReturn(Optional.of(existing));

        store.remember("order-1", "product-1", 3);

        assertThat(existing.getQuantity()).isEqualTo(3);
        assertThat(existing.getNextAttemptAt()).isBefore(LocalDateTime.now().plusSeconds(1));
        verify(repository).save(existing);
    }

    @Test
    void shouldGrowTheDelayOnEveryFailedAttempt() {
        PendingRelease release = PendingRelease.builder()
                .id("release-1")
                .orderId("order-1")
                .productId("product-1")
                .quantity(2)
                .attempts(0)
                .nextAttemptAt(LocalDateTime.now())
                .createdAt(LocalDateTime.now())
                .build();

        store.reschedule(release);

        assertThat(release.getAttempts()).isEqualTo(1);
        // 5L << 1 = 10 seconds
        assertThat(release.getNextAttemptAt())
                .isAfter(LocalDateTime.now().plusSeconds(8))
                .isBefore(LocalDateTime.now().plusSeconds(12));
        verify(repository).save(release);
    }

    /** The delay is capped, otherwise the row would be retried once an hour after a few failures. */
    @Test
    void shouldCapTheDelayAtFiveMinutes() {
        PendingRelease release = PendingRelease.builder()
                .id("release-1")
                .orderId("order-1")
                .productId("product-1")
                .quantity(2)
                .attempts(9)
                .nextAttemptAt(LocalDateTime.now())
                .createdAt(LocalDateTime.now())
                .build();

        store.reschedule(release);

        assertThat(release.getAttempts()).isEqualTo(10);
        assertThat(release.getNextAttemptAt())
                .isAfter(LocalDateTime.now().plusSeconds(290))
                .isBefore(LocalDateTime.now().plusSeconds(310));
    }

    @Test
    void shouldForgetAReleaseTheWarehouseConfirmed() {
        store.forget("release-1");

        verify(repository).deleteById("release-1");
        verify(repository, never()).save(any());
    }
}
