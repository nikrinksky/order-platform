package com.orderplatform.order.service;

import com.orderplatform.events.order.FulfilmentStage;
import com.orderplatform.events.order.FulfilmentUpdatedEvent;
import com.orderplatform.order.model.Order;
import com.orderplatform.order.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Stands in for the payment gateway and the carrier in a demo, so an order reaches
 * {@code COMPLETED} without anyone patching its status.
 *
 * <p>It is a scheduler rather than a chain of delayed messages: every pass looks for orders that
 * sat in a status longer than the configured delay and publishes the next fulfilment stage. That
 * keeps no state of its own, so a restart loses nothing, and an order created before the restart
 * is picked up by the next pass. The stages are spaced out, which makes the flow visible in the UI
 * instead of jumping to {@code COMPLETED}.
 *
 * <p>Off unless {@code app.fulfilment-simulator.enabled=true}: in a real deployment the events come
 * from the payment and delivery systems, and a simulator that also publishes them would fight the
 * real source.
 */
@Component
@RequiredArgsConstructor
@Slf4j
@ConditionalOnProperty(name = "app.fulfilment-simulator.enabled", havingValue = "true")
public class FulfilmentSimulator {

    /** Kafka topic the fulfilment stages are published to. */
    static final String TOPIC_FULFILMENT = "order.fulfilment";

    private final OrderRepository orderRepository;
    private final KafkaTemplate<String, Object> kafkaTemplate;

    /** How long an order has to sit in a status before the simulator advances it. */
    @Value("${app.fulfilment-simulator.stage-delay-ms:5000}")
    private long stageDelayMs;

    /** Advances every order whose current stage has settled. */
    @Scheduled(fixedDelayString = "${app.fulfilment-simulator.interval-ms:2000}")
    public void advanceSettledOrders() {
        LocalDateTime settledBefore = LocalDateTime.now().minusNanos(stageDelayMs * 1_000_000L);
        advance(Order.OrderStatus.RESERVED, FulfilmentStage.PAYMENT_COMPLETED, settledBefore);
        advance(Order.OrderStatus.PAID, FulfilmentStage.SHIPPED, settledBefore);
        advance(Order.OrderStatus.SHIPPED, FulfilmentStage.DELIVERED, settledBefore);
    }

    private void advance(Order.OrderStatus status, FulfilmentStage stage, LocalDateTime settledBefore) {
        List<Order> orders = orderRepository.findByStatusAndUpdatedAtBefore(status, settledBefore);
        for (Order order : orders) {
            publish(order, stage);
        }
    }

    private void publish(Order order, FulfilmentStage stage) {
        try {
            kafkaTemplate.send(TOPIC_FULFILMENT, order.getId(),
                    FulfilmentUpdatedEvent.newBuilder()
                            .setOrderId(order.getId())
                            .setUserId(order.getUserId())
                            .setOrderNumber(order.getOrderNumber())
                            .setStage(stage)
                            .build());
            log.info("Simulated fulfilment stage {} for order {}", stage, order.getId());
        } catch (RuntimeException e) {
            // The next pass retries: the order is still in the same status, so nothing is lost
            log.error("Could not publish the simulated stage {} for order {}",
                    stage, order.getId(), e);
        }
    }
}
