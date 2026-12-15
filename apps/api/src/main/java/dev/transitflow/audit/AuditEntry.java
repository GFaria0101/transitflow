package dev.transitflow.audit;

import java.time.Instant;
import java.util.UUID;

public record AuditEntry(long id, String actor, String action, String referenceType, UUID referenceId,
                         String reason, Instant occurredAt) {
}
