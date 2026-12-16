package dev.transitflow.purchase;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnore;

/** Visão de leitura da compra, com o estado do pagamento e do carregamento. O titular não é exposto. */
public record PurchaseView(UUID id, UUID cardId, @JsonIgnore UUID ownerId, String productCode,
                           @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount, String currency,
                           PurchaseStatus status, Instant createdAt, Instant updatedAt,
                           PaymentInfo payment, LoadingInfo loading) {

    public record PaymentInfo(String providerReference, String status) {
    }

    public record LoadingInfo(UUID id, String status, int attempts, String lastError,
                              Instant nextAttemptAt, Instant completedAt) {
    }
}
