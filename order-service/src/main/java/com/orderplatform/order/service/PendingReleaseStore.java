package com.orderplatform.order.service;

import com.orderplatform.order.model.PendingRelease;
import com.orderplatform.order.repository.PendingReleaseRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;

/**
 * Stores and clears the releases that still have to be delivered to inventory-service.
 *
 * <p>Every method runs in its own transaction. That is the point of the class: the compensation is
 * triggered from a transaction that is about to roll back - an order whose second item could not
 * be reserved never exists - and a row written in that transaction would disappear with it, taking
 * the reminder to give the first item's stock back with it.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PendingReleaseStore {

    private final PendingReleaseRepository repository;

    /**
     * Remembers a release that the warehouse did not confirm.
     *
     * <p>Idempotent per {@code (orderId, productId)}: a compensation retried inside the same order
     * must not pile up duplicate rows, and the stored quantity is what the order actually held.
     *
     * @param orderId order the stock is held for
     * @param productId product to release
     * @param quantity units the order holds
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void remember(String orderId, String productId, int quantity) {
        Optional<PendingRelease> existing = repository.findByOrderIdAndProductId(orderId, productId);
        if (existing.isPresent()) {
            PendingRelease release = existing.get();
            release.setQuantity(quantity);
            release.setNextAttemptAt(LocalDateTime.now());
            repository.save(release);
            return;
        }
        repository.save(PendingRelease.builder()
                .orderId(orderId)
                .productId(productId)
                .quantity(quantity)
                .attempts(0)
                .nextAttemptAt(LocalDateTime.now())
                .createdAt(LocalDateTime.now())
                .build());
        log.warn("Order {} - stock of {} stays reserved until inventory-service confirms the release",
                orderId, productId);
    }

    /**
     * Records a failed attempt and pushes the next one back.
     *
     * @param release the row to reschedule
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void reschedule(PendingRelease release) {
        release.setAttempts(release.getAttempts() + 1);
        release.setNextAttemptAt(LocalDateTime.now().plusSeconds(backoffSeconds(release.getAttempts())));
        repository.save(release);
    }

    /**
     * Drops the row once the warehouse confirmed the release.
     *
     * @param releaseId the row to remove
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void forget(String releaseId) {
        repository.deleteById(releaseId);
    }

    /**
     * Exponential backoff with a ceiling, so a warehouse that is down for a while is retried a few
     * times a minute instead of hammering it.
     */
    private static long backoffSeconds(int attempts) {
        long seconds = 5L << Math.min(attempts, 6);
        return Math.min(seconds, 300);
    }
}
