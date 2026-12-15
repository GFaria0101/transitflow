package dev.transitflow.outbox;

import static dev.transitflow.shared.Jdbc.instant;
import static dev.transitflow.shared.Jdbc.ts;
import static dev.transitflow.shared.Jdbc.uuid;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class OutboxRepository {

    private final JdbcClient jdbc;

    OutboxRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Grava o evento na transação corrente. Deve ser chamado junto com a mudança de negócio. */
    public UUID append(String eventType, UUID aggregateId, String payloadJson, Instant now) {
        UUID eventId = UUID.randomUUID();
        jdbc.sql("""
                        insert into outbox_event (event_id, event_type, aggregate_id, payload, created_at)
                        values (:eventId, :type, :aggregateId, cast(:payload as jsonb), :now)
                        """)
                .param("eventId", eventId)
                .param("type", eventType)
                .param("aggregateId", aggregateId)
                .param("payload", payloadJson)
                .param("now", ts(now))
                .update();
        return eventId;
    }

    /**
     * Trava um lote de eventos não publicados. Outras instâncias do relay pulam as linhas travadas.
     * Eventos que falharam {@code maxAttempts} vezes deixam de ser tentados e ficam para investigação.
     */
    List<OutboxEvent> lockUnpublished(int limit, int maxAttempts) {
        return jdbc.sql("""
                        select id, event_id, event_type, aggregate_id, payload::text as payload, created_at
                        from outbox_event
                        where published_at is null and publish_attempts < :maxAttempts
                        order by id
                        limit :limit
                        for update skip locked
                        """)
                .param("limit", limit)
                .param("maxAttempts", maxAttempts)
                .query((rs, row) -> new OutboxEvent(rs.getLong("id"), uuid(rs, "event_id"),
                        rs.getString("event_type"), uuid(rs, "aggregate_id"), rs.getString("payload"),
                        instant(rs, "created_at")))
                .list();
    }

    void markPublished(long id, Instant now) {
        jdbc.sql("""
                        update outbox_event set published_at = :now, publish_attempts = publish_attempts + 1
                        where id = :id
                        """)
                .param("id", id)
                .param("now", ts(now))
                .update();
    }

    void markFailed(long id, String error) {
        jdbc.sql("""
                        update outbox_event set publish_attempts = publish_attempts + 1, last_error = :error
                        where id = :id
                        """)
                .param("id", id)
                .param("error", truncate(error))
                .update();
    }

    private static String truncate(String value) {
        if (value == null) {
            return null;
        }
        return value.length() <= 500 ? value : value.substring(0, 500);
    }
}
