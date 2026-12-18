package dev.transitflow.processor;

import java.time.Instant;
import java.util.UUID;

/** Linha de {@code loading} travada para uma tentativa, com o que é preciso para executá-la. */
record LoadingState(UUID id, LoadingStatus status, int attempts, Instant nextAttemptAt, Instant createdAt,
                    UUID purchaseId, UUID cardId, String cardNumber, String cardStatus,
                    UUID productId, String productCode, Integer validityDays, Integer trips) {
}
