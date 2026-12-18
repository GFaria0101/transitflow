package dev.transitflow.outbox;

import java.time.Instant;
import java.util.UUID;

/** @param traceParent contexto de rastreamento da transação que gravou o evento (pode ser nulo) */
public record OutboxEvent(long id, UUID eventId, String eventType, UUID aggregateId, String payload,
                          Instant createdAt, String traceParent) {
}
