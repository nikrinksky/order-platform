package com.orderplatform.order.service;

import com.orderplatform.order.dto.CreateOrderRequest;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Two lines of one product used to be reserved separately, but the warehouse holds stock per
 * {@code (orderId, productId)}: the second call was answered with the quantity already held, so an
 * order claiming 5 units had 2 reserved. The lines are summed into one before anything is reserved.
 */
class OrderItemMergeTest {

    private static CreateOrderRequest.OrderItemRequest item(String productId, String name,
                                                            int quantity) {
        return CreateOrderRequest.OrderItemRequest.builder()
                .productId(productId)
                .productName(name)
                .quantity(quantity)
                .build();
    }

    @Test
    void shouldSumQuantitiesOfTheSameProduct() {
        List<CreateOrderRequest.OrderItemRequest> merged = OrderService.mergeDuplicateItems(
                List.of(item("product-1", "Item1", 2), item("product-1", "Item1", 3)));

        assertThat(merged).hasSize(1);
        assertThat(merged.get(0).getProductId()).isEqualTo("product-1");
        assertThat(merged.get(0).getQuantity()).isEqualTo(5);
    }

    @Test
    void shouldKeepDifferentProductsApart() {
        List<CreateOrderRequest.OrderItemRequest> merged = OrderService.mergeDuplicateItems(
                List.of(item("product-1", "Item1", 2), item("product-2", "Item2", 3)));

        assertThat(merged).hasSize(2);
        assertThat(merged).extracting(CreateOrderRequest.OrderItemRequest::getProductId)
                .containsExactly("product-1", "product-2");
    }

    /** The caller's order of the lines is what the response shows, so it has to survive the merge. */
    @Test
    void shouldPreserveTheFirstSeenOrderOfProducts() {
        List<CreateOrderRequest.OrderItemRequest> merged = OrderService.mergeDuplicateItems(
                List.of(item("product-2", "Item2", 1), item("product-1", "Item1", 1),
                        item("product-2", "Item2", 4)));

        assertThat(merged).extracting(CreateOrderRequest.OrderItemRequest::getProductId)
                .containsExactly("product-2", "product-1");
        assertThat(merged.get(0).getQuantity()).isEqualTo(5);
    }

    @Test
    void shouldReturnTheSameListWhenThereAreNoDuplicates() {
        List<CreateOrderRequest.OrderItemRequest> items =
                List.of(item("product-1", "Item1", 2), item("product-2", "Item2", 3));

        assertThat(OrderService.mergeDuplicateItems(items)).hasSameSizeAs(items);
    }

    @Test
    void shouldMergeThreeLinesOfOneProduct() {
        List<CreateOrderRequest.OrderItemRequest> merged = OrderService.mergeDuplicateItems(
                List.of(item("product-1", "Item1", 1), item("product-1", "Item1", 2),
                        item("product-1", "Item1", 3)));

        assertThat(merged).hasSize(1);
        assertThat(merged.get(0).getQuantity()).isEqualTo(6);
    }
}
