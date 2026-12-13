package com.orderplatform.order.service;

import com.orderplatform.events.order.FulfilmentStage;
import com.orderplatform.events.order.FulfilmentUpdatedEvent;
import com.orderplatform.events.order.OrderStatusChangedEvent;
import com.orderplatform.order.client.InventoryClient;
import com.orderplatform.order.model.Order;
import com.orderplatform.order.model.Order.OrderStatus;
import com.orderplatform.order.model.OrderStatusTransitions;
import com.orderplatform.order.repository.OrderRepository;
import com.orderplatform.outbox.OutboxService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.List;

/**
 * Moves an order through {@code PAID}, {@code SHIPPED} and {@code COMPLETED} from fulfilment
 * events, so the lifecycle no longer needs an administrator to patch the status by hand.
 *
 * <p>An order used to stop at {@code RESERVED} and wait for a manager: the demo had no payment and
 * no carrier, so nothing ever reported that the money arrived or the parcel left. The stages now
 * arrive as {@code order.fulfilment} events - from the payment gateway and the carrier in a real
 * deployment, from the simulator in the demo - and the order follows them on its own.
 *
 * <p>The event is treated as the state of the world, not as a single step: a {@code DELIVERED}
 * event means the order was paid and shipped even if those events were missed, so the handler
 * walks the order through the intermediate statuses. Every status it passes is published as
 * {@code order.status-changed}, which keeps the notifications and the audit trail complete.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class FulfilmentEventHandler {

    private static final String TOPIC_ORDER_STATUS_CHANGED = "order.status-changed";

    /** The order the demo walks through when the events arrive out of order or are missed. */
    private static final List<OrderStatus> SAGA = List.of(
            OrderStatus.RESERVED, OrderStatus.PAID, OrderStatus.SHIPPED, OrderStatus.COMPLETED);

    private final OrderRepository orderRepository;
    private final InventoryClient inventoryClient;
    private final OutboxService outboxService;

    /**
     * Applies one fulfilment stage to the order it names.
     *
     * <p>Idempotent by status: a redelivered event that the order already reflects is a no-op, and
     * an order that was cancelled or completed is left alone. A failure to write the stock off
     * propagates on purpose - the consumer then retries the record and, if the warehouse stays
     * unreachable, parks it on the dead letter topic instead of marking an order complete while
     * its stock is still held.
     *
     * @param event the fulfilment stage
     */
    @Transactional
    public void onFulfilmentUpdated(FulfilmentUpdatedEvent event) {
        String orderId = text(event.getOrderId());
        OrderStatus target = targetStatus(event.getStage());

        Order order = orderRepository.findByIdForUpdate(orderId).orElse(null);
        if (order == null) {
            log.warn("Fulfilment event for unknown order {}, dropping it", orderId);
            return;
        }
        if (OrderStatusTransitions.isTerminal(order.getStatus())) {
            log.info("Order {} is already {}, fulfilment stage {} needs no transition",
                    orderId, order.getStatus(), event.getStage());
            return;
        }
        if (order.getStatus() == OrderStatus.NEW) {
            // A paid order that never held its stock is a broken saga: reserving it here would
            // hide the missing reservation instead of surfacing it.
            log.warn("Order {} is still NEW, refusing to advance it on fulfilment stage {}",
                    orderId, event.getStage());
            return;
        }
        if (!advanceTo(order, target)) {
            log.info("Order {} is {}, fulfilment stage {} does not apply",
                    orderId, order.getStatus(), event.getStage());
        }
    }

    /**
     * Walks the order towards the target status, applying every status in between.
     *
     * @return whether the order moved at least one step
     */
    private boolean advanceTo(Order order, OrderStatus target) {
        boolean advanced = false;
        while (order.getStatus() != target) {
            OrderStatus step = nextStep(order.getStatus(), target);
            if (step == null) {
                return advanced;
            }
            if (step == OrderStatus.COMPLETED && !inventoryClient.commit(order.getId())) {
                throw new IllegalStateException("Cannot complete order " + order.getId() +
                        ": inventory-service did not confirm the stock write-off");
            }
            applyTransition(order, step);
            advanced = true;
        }
        return advanced;
    }

    /**
     * Picks the next status on the way to the target.
     *
     * <p>The direct target wins when it is a legal transition; otherwise the next status of the
     * saga is taken, which is how a {@code DELIVERED} event catches an order up from
     * {@code RESERVED}.
     */
    private static OrderStatus nextStep(OrderStatus current, OrderStatus target) {
        EnumSet<OrderStatus> allowed = OrderStatusTransitions.validNextStates(current);
        if (allowed.contains(target)) {
            return target;
        }
        for (OrderStatus candidate : SAGA) {
            if (allowed.contains(candidate) && candidate.ordinal() <= target.ordinal()) {
                return candidate;
            }
        }
        return null;
    }

    /** Applies one status and publishes it, so the order and its events never disagree. */
    private void applyTransition(Order order, OrderStatus status) {
        LocalDateTime now = LocalDateTime.now();
        order.setStatus(status);
        order.setUpdatedAt(now);
        if (status == OrderStatus.PAID) {
            order.setPaidAt(now);
        } else if (status == OrderStatus.SHIPPED) {
            order.setShippedAt(now);
        }
        orderRepository.save(order);
        log.info("Order {} -> {} (fulfilment)", order.getId(), status);

        outboxService.append(TOPIC_ORDER_STATUS_CHANGED, order.getId(),
                order.getId() + ":STATUS:" + status.name(),
                OrderStatusChangedEvent.newBuilder()
                        .setOrderId(order.getId())
                        .setUserId(order.getUserId())
                        .setOrderNumber(order.getOrderNumber())
                        .setStatus(status.name())
                        .build());
    }

    private static OrderStatus targetStatus(FulfilmentStage stage) {
        return switch (stage) {
            case PAYMENT_COMPLETED -> OrderStatus.PAID;
            case SHIPPED -> OrderStatus.SHIPPED;
            case DELIVERED -> OrderStatus.COMPLETED;
        };
    }

    private static String text(CharSequence value) {
        return value == null ? null : value.toString();
    }
}
