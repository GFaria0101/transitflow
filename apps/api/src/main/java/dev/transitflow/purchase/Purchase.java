package dev.transitflow.purchase;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record Purchase(UUID id, String idempotencyKey, String requestHash, UUID cardId, UUID productId,
                       BigDecimal amount, String currency, PurchaseStatus status,
                       Instant createdAt, Instant updatedAt) {
}
