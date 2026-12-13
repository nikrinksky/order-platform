package com.orderplatform.order.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * A stock release that could not be delivered to inventory-service and has to be retried.
 *
 * <p>The compensation used to be fire-and-forget: the order was cancelled, the warehouse was down,
 * the release was logged and the stock stayed held for good. The order no longer claims to have
 * given the goods back until this row is gone, and the retry job keeps trying until the warehouse
 * answers.
 *
 * <p>It is a row rather than a message on a topic on purpose: it is written in its own transaction,
 * so it survives the rollback of the order transaction that triggered the compensation.
 */
@Entity
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(
        name = "pending_release",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_pending_release_order_product", columnNames = {"order_id", "product_id"}),
        indexes = @Index(name = "idx_pending_release_due", columnList = "next_attempt_at")
)
public class PendingRelease {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private String id;

    @Column(name = "order_id", nullable = false, length = 64)
    private String orderId;

    @Column(name = "product_id", nullable = false, length = 64)
    private String productId;

    @Column(nullable = false)
    private int quantity;

    /** How many times the release has been attempted; grows the backoff. */
    @Column(nullable = false)
    private int attempts;

    @Column(name = "next_attempt_at", nullable = false)
    private LocalDateTime nextAttemptAt;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;
}
