package dev.transitflow.purchase;

import static dev.transitflow.shared.Jdbc.instant;
import static dev.transitflow.shared.Jdbc.ts;
import static dev.transitflow.shared.Jdbc.uuid;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class PurchaseRepository {

    private static final String COLUMNS = """
            id, idempotency_key, request_hash, card_id, product_id, amount, currency, status, created_at, updated_at""";

    private final JdbcClient jdbc;

    PurchaseRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Insere a compra se a chave de idempotência ainda não existir. Com {@code ON CONFLICT DO NOTHING},
     * uma requisição concorrente com a mesma chave espera a primeira transação e não insere nada.
     */
    Optional<UUID> insertIfAbsent(UUID buyerId, String idempotencyKey, String requestHash, UUID cardId, UUID productId,
                                  BigDecimal amount, String currency, Instant now) {
        return jdbc.sql("""
                        insert into purchase (id, buyer_id, idempotency_key, request_hash, card_id, product_id,
                                              amount, currency, status, created_at, updated_at)
                        values (:id, :buyerId, :key, :hash, :cardId, :productId, :amount, :currency,
                                'PENDING_PAYMENT', :now, :now)
                        on conflict (buyer_id, idempotency_key) do nothing
                        returning id
                        """)
                .param("id", UUID.randomUUID())
                .param("buyerId", buyerId)
                .param("key", idempotencyKey)
                .param("hash", requestHash)
                .param("cardId", cardId)
                .param("productId", productId)
                .param("amount", amount)
                .param("currency", currency)
                .param("now", ts(now))
                .query(UUID.class)
                .optional();
    }

    Optional<Purchase> findByIdempotencyKey(UUID buyerId, String key) {
        return jdbc.sql("select " + COLUMNS + " from purchase where buyer_id = :buyerId and idempotency_key = :key")
                .param("buyerId", buyerId)
                .param("key", key)
                .query(PurchaseRepository::map)
                .optional();
    }

    public Optional<Purchase> findById(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from purchase where id = :id")
                .param("id", id)
                .query(PurchaseRepository::map)
                .optional();
    }

    /**
     * Muda o estado só se a compra estiver no estado esperado.
     *
     * @return {@code true} se a linha foi alterada
     */
    public boolean transition(UUID id, PurchaseStatus from, PurchaseStatus to, Instant now) {
        return jdbc.sql("""
                        update purchase set status = :to, updated_at = :now
                        where id = :id and status = :from
                        """)
                .param("id", id)
                .param("from", from.name())
                .param("to", to.name())
                .param("now", ts(now))
                .update() == 1;
    }

    private static Purchase map(ResultSet rs, int row) throws SQLException {
        return new Purchase(uuid(rs, "id"), rs.getString("idempotency_key"), rs.getString("request_hash"),
                uuid(rs, "card_id"), uuid(rs, "product_id"), rs.getBigDecimal("amount"),
                rs.getString("currency"), PurchaseStatus.valueOf(rs.getString("status")),
                instant(rs, "created_at"), instant(rs, "updated_at"));
    }
}
