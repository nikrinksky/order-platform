package com.orderplatform.order.repository;

import com.orderplatform.order.model.PendingRelease;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface PendingReleaseRepository extends JpaRepository<PendingRelease, String> {

    Optional<PendingRelease> findByOrderIdAndProductId(String orderId, String productId);

    /**
     * The releases that are due for another attempt.
     *
     * <p>Bounded on purpose: one unreachable warehouse must not turn a single pass into an
     * unbounded loop over every order ever cancelled.
     *
     * @param now the moment to compare against
     * @return due releases, oldest attempt first
     */
    List<PendingRelease> findTop50ByNextAttemptAtBeforeOrderByNextAttemptAtAsc(LocalDateTime now);
}
