package com.orderplatform.order.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Retries the stock releases the warehouse did not confirm.
 *
 * <p>Without it the compensation was final: the order was cancelled, the release failed and the
 * goods stayed out of circulation forever. The job keeps working through the saved releases and
 * stops as soon as the warehouse confirms them.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class PendingReleaseJob {

    private final StockReleaseService stockReleaseService;

    /** Delivers every release that is due; each failed one is rescheduled with a longer delay. */
    @Scheduled(fixedDelayString = "${app.pending-release.interval-ms:15000}")
    public void retryPendingReleases() {
        int delivered = stockReleaseService.retryPending();
        if (delivered > 0) {
            log.info("Delivered {} deferred stock release(s)", delivered);
        }
    }
}
