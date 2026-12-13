package com.orderplatform.order.listener;

import com.orderplatform.events.order.FulfilmentUpdatedEvent;
import com.orderplatform.order.service.FulfilmentEventHandler;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Component;

/**
 * Consumes {@code order.fulfilment} and advances the order.
 *
 * <p>Manual ack, like the reservation listener: the offset moves only after the status is stored,
 * so a crash between the two replays the stage instead of losing it. The handler is idempotent by
 * status, which makes the replay harmless.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class FulfilmentUpdatedListener {

    private final FulfilmentEventHandler handler;

    @KafkaListener(topics = "order.fulfilment", groupId = "order-service-group")
    public void onFulfilmentUpdated(FulfilmentUpdatedEvent event, Acknowledgment acknowledgment) {
        log.info("Received order.fulfilment stage {} for order {}", event.getStage(), event.getOrderId());
        handler.onFulfilmentUpdated(event);
        acknowledgment.acknowledge();
    }
}
