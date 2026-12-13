package com.orderplatform.order.listener;

import com.orderplatform.events.order.FulfilmentStage;
import com.orderplatform.events.order.FulfilmentUpdatedEvent;
import com.orderplatform.order.service.FulfilmentEventHandler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.support.Acknowledgment;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * The offset must move only after the status is stored: an event whose handler failed has to be
 * redelivered, not acknowledged away.
 */
@ExtendWith(MockitoExtension.class)
class FulfilmentUpdatedListenerTest {

    @Mock
    private FulfilmentEventHandler handler;

    @Mock
    private Acknowledgment acknowledgment;

    @InjectMocks
    private FulfilmentUpdatedListener listener;

    private static FulfilmentUpdatedEvent event() {
        return FulfilmentUpdatedEvent.newBuilder()
                .setOrderId("order-1")
                .setUserId("user-1")
                .setOrderNumber("ORD-1")
                .setStage(FulfilmentStage.PAYMENT_COMPLETED)
                .build();
    }

    @Test
    void shouldAcknowledgeAfterTheStatusIsStored() {
        FulfilmentUpdatedEvent event = event();

        listener.onFulfilmentUpdated(event, acknowledgment);

        verify(handler).onFulfilmentUpdated(event);
        verify(acknowledgment).acknowledge();
    }

    @Test
    void shouldLeaveTheOffsetAloneWhenTheHandlerFails() {
        FulfilmentUpdatedEvent event = event();
        doThrow(new IllegalStateException("inventory-service is down"))
                .when(handler).onFulfilmentUpdated(event);

        assertThatThrownBy(() -> listener.onFulfilmentUpdated(event, acknowledgment))
                .isInstanceOf(IllegalStateException.class);
        verify(acknowledgment, never()).acknowledge();
    }
}
