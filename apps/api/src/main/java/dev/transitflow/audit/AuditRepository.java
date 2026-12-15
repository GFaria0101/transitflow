package dev.transitflow.audit;

import static dev.transitflow.shared.Jdbc.instant;
import static dev.transitflow.shared.Jdbc.ts;
import static dev.transitflow.shared.Jdbc.uuid;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class AuditRepository {

    private final JdbcClient jdbc;

    AuditRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Grava na transação corrente, para que a ação e o registro sejam confirmados juntos. */
    public void record(String actor, String action, String referenceType, UUID referenceId, String reason,
                       Instant now) {
        jdbc.sql("""
                        insert into audit_entry (actor, action, reference_type, reference_id, reason, occurred_at)
                        values (:actor, :action, :referenceType, :referenceId, :reason, :now)
                        """)
                .param("actor", actor)
                .param("action", action)
                .param("referenceType", referenceType)
                .param("referenceId", referenceId)
                .param("reason", reason)
                .param("now", ts(now))
                .update();
    }

    public List<AuditEntry> findByReference(UUID referenceId) {
        return jdbc.sql("""
                        select id, actor, action, reference_type, reference_id, reason, occurred_at
                        from audit_entry
                        where reference_id = :referenceId
                        order by occurred_at, id
                        """)
                .param("referenceId", referenceId)
                .query((rs, row) -> new AuditEntry(rs.getLong("id"), rs.getString("actor"), rs.getString("action"),
                        rs.getString("reference_type"), uuid(rs, "reference_id"), rs.getString("reason"),
                        instant(rs, "occurred_at")))
                .list();
    }
}
