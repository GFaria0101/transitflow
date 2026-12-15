package dev.transitflow.loading;

import java.time.Instant;
import java.util.UUID;

public record Loading(UUID id, UUID purchaseId, LoadingStatus status, int attempts, Instant nextAttemptAt,
                      String lastError, Instant createdAt, Instant updatedAt, Instant completedAt) {
}
