package dev.transitflow.payment;

import static dev.transitflow.shared.Jdbc.ts;
import static dev.transitflow.shared.Jdbc.uuid;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class PaymentRepository {

    private final JdbcClient jdbc;

    PaymentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public String createPending(UUID purchaseId, Instant now) {
        String reference = "PAY-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20).toUpperCase();
        jdbc.sql("""
                        insert into payment (id, purchase_id, provider_reference, status, created_at, updated_at)
                        values (:id, :purchaseId, :reference, 'PENDING', :now, :now)
                        """)
                .param("id", UUID.randomUUID())
                .param("purchaseId", purchaseId)
                .param("reference", reference)
                .param("now", ts(now))
                .update();
        return reference;
    }

    Optional<PaymentRow> findByReference(String reference) {
        return jdbc.sql("select purchase_id, status from payment where provider_reference = :reference")
                .param("reference", reference)
                .query((rs, row) -> new PaymentRow(uuid(rs, "purchase_id"),
                        PaymentStatus.valueOf(rs.getString("status"))))
                .optional();
    }

    /** Só pagamentos pendentes mudam de estado: o primeiro resultado final aceito vence. */
    boolean completeIfPending(String reference, PaymentStatus result, Instant now) {
        return jdbc.sql("""
                        update payment set status = :status, updated_at = :now
                        where provider_reference = :reference and status = 'PENDING'
                        """)
                .param("status", result.name())
                .param("reference", reference)
                .param("now", ts(now))
                .update() == 1;
    }

    record PaymentRow(UUID purchaseId, PaymentStatus status) {
    }
}
