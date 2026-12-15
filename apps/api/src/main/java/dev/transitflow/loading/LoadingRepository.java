package dev.transitflow.loading;

import static dev.transitflow.shared.Jdbc.instant;
import static dev.transitflow.shared.Jdbc.ts;
import static dev.transitflow.shared.Jdbc.uuid;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class LoadingRepository {

    private static final String COLUMNS = """
            id, purchase_id, status, attempts, next_attempt_at, last_error, created_at, updated_at, completed_at""";

    private final JdbcClient jdbc;

    LoadingRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    UUID insert(UUID purchaseId, Instant now) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        insert into loading (id, purchase_id, status, attempts, created_at, updated_at)
                        values (:id, :purchaseId, 'PENDING', 0, :now, :now)
                        """)
                .param("id", id)
                .param("purchaseId", purchaseId)
                .param("now", ts(now))
                .update();
        return id;
    }

    /** Trava o carregamento para uma tentativa. Vazio se outro worker já estiver com ele. */
    Optional<Loading> lockForAttempt(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from loading where id = :id for update skip locked")
                .param("id", id)
                .query(LoadingRepository::map)
                .optional();
    }

    Optional<Loading> findById(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from loading where id = :id")
                .param("id", id)
                .query(LoadingRepository::map)
                .optional();
    }

    List<UUID> findDueRetries(Instant now, int limit) {
        return jdbc.sql("""
                        select id from loading
                        where status = 'RETRY_SCHEDULED' and next_attempt_at <= :now
                        order by next_attempt_at
                        limit :limit
                        """)
                .param("now", ts(now))
                .param("limit", limit)
                .query(UUID.class)
                .list();
    }

    List<Loading> findByStatus(LoadingStatus status, int limit) {
        return jdbc.sql("select " + COLUMNS + " from loading where status = :status order by updated_at desc limit :limit")
                .param("status", status.name())
                .param("limit", limit)
                .query(LoadingRepository::map)
                .list();
    }

    void markCompleted(UUID id, int attempts, Instant now) {
        jdbc.sql("""
                        update loading set status = 'COMPLETED', attempts = :attempts, next_attempt_at = null,
                                           last_error = null, updated_at = :now, completed_at = :now
                        where id = :id
                        """)
                .param("id", id)
                .param("attempts", attempts)
                .param("now", ts(now))
                .update();
    }

    void scheduleRetry(UUID id, int attempts, Instant nextAttemptAt, String error, Instant now) {
        jdbc.sql("""
                        update loading set status = 'RETRY_SCHEDULED', attempts = :attempts,
                                           next_attempt_at = :next, last_error = :error, updated_at = :now
                        where id = :id
                        """)
                .param("id", id)
                .param("attempts", attempts)
                .param("next", ts(nextAttemptAt))
                .param("error", truncate(error))
                .param("now", ts(now))
                .update();
    }

    void markFailed(UUID id, int attempts, String error, Instant now) {
        jdbc.sql("""
                        update loading set status = 'FAILED', attempts = :attempts, next_attempt_at = null,
                                           last_error = :error, updated_at = :now
                        where id = :id
                        """)
                .param("id", id)
                .param("attempts", attempts)
                .param("error", truncate(error))
                .param("now", ts(now))
                .update();
    }

    /** Volta um carregamento falhado para a fila. Só altera se ainda estiver {@code FAILED}. */
    boolean resetForReprocess(UUID id, Instant now) {
        return jdbc.sql("""
                        update loading set status = 'RETRY_SCHEDULED', attempts = 0, next_attempt_at = :now,
                                           updated_at = :now
                        where id = :id and status = 'FAILED'
                        """)
                .param("id", id)
                .param("now", ts(now))
                .update() == 1;
    }

    private static Loading map(ResultSet rs, int row) throws SQLException {
        return new Loading(uuid(rs, "id"), uuid(rs, "purchase_id"), LoadingStatus.valueOf(rs.getString("status")),
                rs.getInt("attempts"), instant(rs, "next_attempt_at"), rs.getString("last_error"),
                instant(rs, "created_at"), instant(rs, "updated_at"), instant(rs, "completed_at"));
    }

    private static String truncate(String value) {
        if (value == null) {
            return null;
        }
        return value.length() <= 500 ? value : value.substring(0, 500);
    }
}
