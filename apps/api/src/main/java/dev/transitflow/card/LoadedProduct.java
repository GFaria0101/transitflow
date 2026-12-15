package dev.transitflow.card;

import java.time.Instant;
import java.util.UUID;

public record LoadedProduct(UUID id, UUID cardId, String productCode, UUID purchaseId,
                            Instant validFrom, Instant validUntil, Integer tripsRemaining, Instant loadedAt) {
}
