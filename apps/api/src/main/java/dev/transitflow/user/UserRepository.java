package dev.transitflow.user;

import static dev.transitflow.shared.Jdbc.ts;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class UserRepository {

    private final JdbcClient jdbc;

    UserRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<UUID> insertIfAbsent(String externalId, String displayName, Instant now) {
        return jdbc.sql("""
                        insert into app_user (id, external_id, display_name, created_at)
                        values (:id, :externalId, :displayName, :now)
                        on conflict (external_id) do nothing
                        returning id
                        """)
                .param("id", UUID.randomUUID())
                .param("externalId", externalId)
                .param("displayName", displayName)
                .param("now", ts(now))
                .query(UUID.class)
                .optional();
    }

    public boolean exists(UUID userId) {
        return jdbc.sql("select exists(select 1 from app_user where id = :id)")
                .param("id", userId)
                .query(Boolean.class)
                .single();
    }
}
