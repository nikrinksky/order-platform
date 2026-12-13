package com.orderplatform.order.service;

import com.orderplatform.order.client.InventoryClient;
import com.orderplatform.order.model.OrderItem;
import com.orderplatform.order.model.PendingRelease;
import com.orderplatform.order.repository.PendingReleaseRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Gives stock back to the warehouse and makes sure it actually happens.
 *
 * <p>A compensation used to be best-effort: the call failed, the error went to the log, the order
 * was cancelled and the stock stayed reserved for good. Every release is now either confirmed by
 * inventory-service or written down in {@code pending_release}, and the retry job keeps trying
 * until the warehouse answers. An order is only really cancelled once its stock is free again.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class StockReleaseService {

    private final InventoryClient inventoryClient;
    private final PendingReleaseStore pendingReleaseStore;
    private final PendingReleaseRepository pendingReleaseRepository;

    /**
     * Releases the stock of the given items, remembering the ones that could not be released.
     *
     * <p>One failing position does not stop the others: each is attempted, and only the failed
     * ones are remembered.
     *
     * @param orderId order the stock is held for
     * @param items items to release
     */
    public void releaseAll(String orderId, List<OrderItem> items) {
        for (OrderItem item : items) {
            release(orderId, item.getProductId(), item.getQuantity());
        }
    }


    /**
     * Releases one position, falling back to a saved retry when the warehouse refuses or is down.
     *
     * @param orderId order the stock is held for
     * @param productId product to release
     * @param quantity units the order holds
     * @return whether the warehouse confirmed the release right away
     */
    public boolean release(String orderId, String productId, int quantity) {
        if (tryRelease(orderId, productId, quantity)) {
            return true;
        }
        pendingReleaseStore.remember(orderId, productId, quantity);
        return false;
    }

    /**
     * One pass over the releases that are due.
     *
     * <p>Called by the scheduler. A release that succeeds is dropped; a failed one is pushed back
     * with a growing delay, so an outage does not turn into a retry storm.
     *
     * @return how many releases were delivered
     */
    public int retryPending() {
        List<PendingRelease> due = pendingReleaseRepository
                .findTop50ByNextAttemptAtBeforeOrderByNextAttemptAtAsc(LocalDateTime.now());
        int delivered = 0;
        for (PendingRelease release : due) {
            if (tryRelease(release.getOrderId(), release.getProductId(), release.getQuantity())) {
                pendingReleaseStore.forget(release.getId());
                delivered++;
                log.info("Order {} - deferred release of {} x {} confirmed after {} attempt(s)",
                        release.getOrderId(), release.getQuantity(), release.getProductId(),
                        release.getAttempts() + 1);
            } else {
                pendingReleaseStore.reschedule(release);
            }
        }
        return delivered;
    }

    private boolean tryRelease(String orderId, String productId, int quantity) {
        try {
            return inventoryClient.release(productId, quantity, orderId);
        } catch (RuntimeException e) {
            log.warn("Order {} - release of {} x {} failed, it will be retried: {}",
                    orderId, quantity, productId, e.toString());
            return false;
        }
    }
}
