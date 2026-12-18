package dev.transitflow.processor;

import static dev.transitflow.processor.Jdbc.instant;
import static dev.transitflow.processor.Jdbc.nullableInt;
import static dev.transitflow.processor.Jdbc.ts;
import static dev.transitflow.processor.Jdbc.uuid;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class LoadingRepository {

    private final JdbcClient jdbc;

    LoadingRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Trava o carregamento ({@code FOR UPDATE OF l SKIP LOCKED}) e traz compra, cartão e produto na
     * mesma consulta. Vazio se outro worker estiver com a linha ou se ela não existir.
     */
    Optional<LoadingState> lockForAttempt(UUID id) {
        return jdbc.sql("""
                        select l.id, l.status, l.attempts, l.next_attempt_at, l.created_at, p.id as purchase_id,
                               c.id as card_id, c.number, c.status as card_status,
                               pr.id as product_id, pr.code, pr.validity_days, pr.trips
                        from loading l
                        join purchase p on p.id = l.purchase_id
                        join card c on c.id = p.card_id
                        join product pr on pr.id = p.product_id
                        where l.id = :id
                        for update of l skip locked
                        """)
                .param("id", id)
                .query((rs, row) -> new LoadingState(uuid(rs, "id"), LoadingStatus.valueOf(rs.getString("status")),
                        rs.getInt("attempts"), instant(rs, "next_attempt_at"), instant(rs, "created_at"),
                        uuid(rs, "purchase_id"),
                        uuid(rs, "card_id"), rs.getString("number"), rs.getString("card_status"),
                        uuid(rs, "product_id"), rs.getString("code"), nullableInt(rs, "validity_days"),
                        nullableInt(rs, "trips")))
                .optional();
    }

    boolean exists(UUID id) {
        return jdbc.sql("select exists(select 1 from loading where id = :id)")
                .param("id", id).query(Boolean.class).single();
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

    void markCompleted(UUID id, int attempts, Instant now) {
        jdbc.sql("""
                        update loading set status = 'COMPLETED', attempts = :attempts, next_attempt_at = null,
                                           last_error = null, updated_at = :now, completed_at = :now
                        where id = :id
                        """)
                .param("id", id).param("attempts", attempts).param("now", ts(now)).update();
    }

    void scheduleRetry(UUID id, int attempts, Instant nextAttemptAt, String error, Instant now) {
        jdbc.sql("""
                        update loading set status = 'RETRY_SCHEDULED', attempts = :attempts,
                                           next_attempt_at = :next, last_error = :error, updated_at = :now
                        where id = :id
                        """)
                .param("id", id).param("attempts", attempts).param("next", ts(nextAttemptAt))
                .param("error", truncate(error)).param("now", ts(now)).update();
    }

    void markFailed(UUID id, int attempts, String error, Instant now) {
        jdbc.sql("""
                        update loading set status = 'FAILED', attempts = :attempts, next_attempt_at = null,
                                           last_error = :error, updated_at = :now
                        where id = :id
                        """)
                .param("id", id).param("attempts", attempts).param("error", truncate(error))
                .param("now", ts(now)).update();
    }

    /** Adiciona o título ao cartão. {@code purchase_id} é único: uma compra gera no máximo um título. */
    boolean addLoadedProduct(LoadingState loading, Instant validUntil, Instant now) {
        return jdbc.sql("""
                        insert into loaded_product
                            (id, card_id, product_id, purchase_id, valid_from, valid_until, trips_remaining, loaded_at)
                        values (:id, :cardId, :productId, :purchaseId, :now, :validUntil, :trips, :now)
                        on conflict (purchase_id) do nothing
                        """)
                .param("id", UUID.randomUUID())
                .param("cardId", loading.cardId())
                .param("productId", loading.productId())
                .param("purchaseId", loading.purchaseId())
                .param("validUntil", ts(validUntil))
                .param("trips", loading.trips())
                .param("now", ts(now))
                .update() == 1;
    }

    void transitionPurchase(UUID purchaseId, String from, String to, Instant now) {
        jdbc.sql("update purchase set status = :to, updated_at = :now where id = :id and status = :from")
                .param("id", purchaseId).param("from", from).param("to", to).param("now", ts(now)).update();
    }

    private static String truncate(String value) {
        return value == null || value.length() <= 500 ? value : value.substring(0, 500);
    }
}
