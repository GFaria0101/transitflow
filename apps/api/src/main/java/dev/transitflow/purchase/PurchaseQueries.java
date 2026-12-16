package dev.transitflow.purchase;

import static dev.transitflow.shared.Jdbc.instant;
import static dev.transitflow.shared.Jdbc.uuid;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class PurchaseQueries {

    private static final String SELECT = """
            select p.id, p.card_id, c.owner_id, pr.code, p.amount, p.currency, p.status, p.created_at, p.updated_at,
                   pay.provider_reference, pay.status as payment_status,
                   l.id as loading_id, l.status as loading_status, l.attempts, l.last_error,
                   l.next_attempt_at, l.completed_at
            from purchase p
            join card c on c.id = p.card_id
            join product pr on pr.id = p.product_id
            join payment pay on pay.purchase_id = p.id
            left join loading l on l.purchase_id = p.id
            """;

    private final JdbcClient jdbc;

    PurchaseQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<PurchaseView> findById(UUID id) {
        return jdbc.sql(SELECT + " where p.id = :id")
                .param("id", id)
                .query(PurchaseQueries::map)
                .optional();
    }

    List<PurchaseView> findByCard(UUID cardId, int limit) {
        return jdbc.sql(SELECT + " where p.card_id = :cardId order by p.created_at desc limit :limit")
                .param("cardId", cardId)
                .param("limit", limit)
                .query(PurchaseQueries::map)
                .list();
    }

    private static PurchaseView map(ResultSet rs, int row) throws SQLException {
        UUID loadingId = uuid(rs, "loading_id");
        PurchaseView.LoadingInfo loading = loadingId == null ? null : new PurchaseView.LoadingInfo(
                loadingId, rs.getString("loading_status"), rs.getInt("attempts"), rs.getString("last_error"),
                instant(rs, "next_attempt_at"), instant(rs, "completed_at"));
        return new PurchaseView(uuid(rs, "id"), uuid(rs, "card_id"), uuid(rs, "owner_id"), rs.getString("code"),
                rs.getBigDecimal("amount"), rs.getString("currency"),
                PurchaseStatus.valueOf(rs.getString("status")),
                instant(rs, "created_at"), instant(rs, "updated_at"),
                new PurchaseView.PaymentInfo(rs.getString("provider_reference"), rs.getString("payment_status")),
                loading);
    }
}
