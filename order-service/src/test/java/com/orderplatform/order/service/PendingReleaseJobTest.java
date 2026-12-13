package com.orderplatform.order.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The job is the only thing that keeps trying a release the warehouse refused, so one pass has to
 * hand the work to the service and nothing more.
 */
@ExtendWith(MockitoExtension.class)
class PendingReleaseJobTest {

    @Mock
    private StockReleaseService stockReleaseService;

    @InjectMocks
    private PendingReleaseJob job;

    @Test
    void shouldRetryEveryDueRelease() {
        when(stockReleaseService.retryPending()).thenReturn(2);

        job.retryPendingReleases();

        verify(stockReleaseService).retryPending();
    }
}
