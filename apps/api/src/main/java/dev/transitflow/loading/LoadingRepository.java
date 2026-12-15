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

    Optional<Loading> findById(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from loading where id = :id")
                .param("id", id)
                .query(LoadingRepository::map)
                .optional();
    }

    List<Loading> findByStatus(LoadingStatus status, int limit) {
        return jdbc.sql("select " + COLUMNS + " from loading where status = :status order by updated_at desc limit :limit")
                .param("status", status.name())
                .param("limit", limit)
                .query(LoadingRepository::map)
                .list();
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
}
