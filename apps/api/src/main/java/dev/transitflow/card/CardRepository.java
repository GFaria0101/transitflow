package dev.transitflow.card;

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
public class CardRepository {

    private static final String COLUMNS = "id, number, owner_id, status, created_at";

    private final JdbcClient jdbc;

    CardRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Card issue(UUID ownerId, Instant now) {
        return jdbc.sql("""
                        insert into card (id, number, owner_id, status, created_at)
                        values (:id, 'TF' || nextval('card_number_seq'), :ownerId, 'ACTIVE', :now)
                        returning""" + " " + COLUMNS)
                .param("id", UUID.randomUUID())
                .param("ownerId", ownerId)
                .param("now", ts(now))
                .query(CardRepository::map)
                .single();
    }

    public Optional<Card> findById(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from card where id = :id")
                .param("id", id)
                .query(CardRepository::map)
                .optional();
    }

    List<Card> findByOwner(UUID ownerId) {
        return jdbc.sql("select " + COLUMNS + " from card where owner_id = :ownerId order by created_at")
                .param("ownerId", ownerId)
                .query(CardRepository::map)
                .list();
    }

    private static Card map(ResultSet rs, int row) throws SQLException {
        return new Card(uuid(rs, "id"), rs.getString("number"), uuid(rs, "owner_id"),
                CardStatus.valueOf(rs.getString("status")), instant(rs, "created_at"));
    }
}
