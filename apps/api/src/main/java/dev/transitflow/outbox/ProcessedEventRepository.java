package dev.transitflow.outbox;

import static dev.transitflow.shared.Jdbc.ts;

import java.time.Instant;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Deduplicação de eventos recebidos: cada consumidor processa um {@code eventId} uma única vez. */
@Repository
public class ProcessedEventRepository {

    private final JdbcClient jdbc;

    ProcessedEventRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Registra o evento na transação corrente.
     *
     * @return {@code false} se o evento já tinha sido processado por esse consumidor
     */
    public boolean tryMarkProcessed(String consumer, UUID eventId, Instant now) {
        return jdbc.sql("""
                        insert into processed_event (consumer, event_id, processed_at)
                        values (:consumer, :eventId, :now)
                        on conflict do nothing
                        """)
                .param("consumer", consumer)
                .param("eventId", eventId)
                .param("now", ts(now))
                .update() == 1;
    }
}
