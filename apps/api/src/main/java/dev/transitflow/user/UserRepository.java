package dev.transitflow.user;

import static dev.transitflow.shared.Jdbc.ts;

import java.time.Instant;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class UserRepository {

    private final JdbcClient jdbc;

    UserRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Devolve o usuário com esse {@code external_id} (o {@code sub} do Keycloak), criando-o no
     * primeiro acesso. Seguro sob concorrência: duas requisições simultâneas do mesmo usuário novo
     * resultam em uma única linha.
     */
    public UUID findOrCreate(String externalId, String displayName, Instant now) {
        jdbc.sql("""
                        insert into app_user (id, external_id, display_name, created_at)
                        values (:id, :externalId, :displayName, :now)
                        on conflict (external_id) do nothing
                        """)
                .param("id", UUID.randomUUID())
                .param("externalId", externalId)
                .param("displayName", displayName.length() > 100 ? displayName.substring(0, 100) : displayName)
                .param("now", ts(now))
                .update();
        return jdbc.sql("select id from app_user where external_id = :externalId")
                .param("externalId", externalId)
                .query(UUID.class)
                .single();
    }
}
