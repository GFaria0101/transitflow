package dev.transitflow.processor;

import static dev.transitflow.processor.Jdbc.ts;

import java.time.Instant;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class ProcessedEventRepository {

    private final JdbcClient jdbc;

    ProcessedEventRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** @return {@code false} se o evento já tinha sido processado por esse consumidor */
    boolean tryMarkProcessed(String consumer, UUID eventId, Instant now) {
        return jdbc.sql("""
                        insert into processed_event (consumer, event_id, processed_at)
                        values (:consumer, :eventId, :now)
                        on conflict do nothing
                        """)
                .param("consumer", consumer).param("eventId", eventId).param("now", ts(now))
                .update() == 1;
    }
}
