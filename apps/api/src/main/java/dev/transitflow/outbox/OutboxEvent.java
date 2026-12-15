package dev.transitflow.outbox;

import java.time.Instant;
import java.util.UUID;

public record OutboxEvent(long id, UUID eventId, String eventType, UUID aggregateId, String payload,
                          Instant createdAt) {
}
