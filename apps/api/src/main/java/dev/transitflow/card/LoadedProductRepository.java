package dev.transitflow.card;

import static dev.transitflow.shared.Jdbc.instant;
import static dev.transitflow.shared.Jdbc.nullableInt;
import static dev.transitflow.shared.Jdbc.ts;
import static dev.transitflow.shared.Jdbc.uuid;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class LoadedProductRepository {

    private final JdbcClient jdbc;

    LoadedProductRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Adiciona o título ao cartão. A chave única em {@code purchase_id} garante que uma compra
     * gera no máximo um título, mesmo que o carregamento seja executado mais de uma vez.
     *
     * @return {@code true} se o título foi inserido agora
     */
    public boolean addIfAbsent(UUID cardId, UUID productId, UUID purchaseId,
                               Instant validFrom, Instant validUntil, Integer trips, Instant now) {
        return jdbc.sql("""
                        insert into loaded_product
                            (id, card_id, product_id, purchase_id, valid_from, valid_until, trips_remaining, loaded_at)
                        values (:id, :cardId, :productId, :purchaseId, :validFrom, :validUntil, :trips, :now)
                        on conflict (purchase_id) do nothing
                        """)
                .param("id", UUID.randomUUID())
                .param("cardId", cardId)
                .param("productId", productId)
                .param("purchaseId", purchaseId)
                .param("validFrom", ts(validFrom))
                .param("validUntil", ts(validUntil))
                .param("trips", trips)
                .param("now", ts(now))
                .update() == 1;
    }

    List<LoadedProduct> findByCard(UUID cardId) {
        return jdbc.sql("""
                        select lp.id, lp.card_id, p.code, lp.purchase_id, lp.valid_from, lp.valid_until,
                               lp.trips_remaining, lp.loaded_at
                        from loaded_product lp
                        join product p on p.id = lp.product_id
                        where lp.card_id = :cardId
                        order by lp.loaded_at desc
                        """)
                .param("cardId", cardId)
                .query((rs, row) -> new LoadedProduct(uuid(rs, "id"), uuid(rs, "card_id"), rs.getString("code"),
                        uuid(rs, "purchase_id"), instant(rs, "valid_from"), instant(rs, "valid_until"),
                        nullableInt(rs, "trips_remaining"), instant(rs, "loaded_at")))
                .list();
    }
}
