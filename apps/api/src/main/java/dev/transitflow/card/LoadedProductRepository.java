package dev.transitflow.card;

import static dev.transitflow.shared.Jdbc.instant;
import static dev.transitflow.shared.Jdbc.nullableInt;
import static dev.transitflow.shared.Jdbc.uuid;

import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Leitura dos títulos carregados. A escrita é do {@code loading-processor}. */
@Repository
public class LoadedProductRepository {

    private final JdbcClient jdbc;

    LoadedProductRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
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
