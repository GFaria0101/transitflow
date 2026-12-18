package dev.transitflow.payment;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import dev.transitflow.loading.LoadingService;
import dev.transitflow.outbox.ProcessedEventRepository;
import dev.transitflow.purchase.PurchaseRepository;
import dev.transitflow.purchase.PurchaseStatus;
import dev.transitflow.shared.ApiException;
import dev.transitflow.shared.Tracing;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class PaymentCallbackService {

    static final String CONSUMER = "payment-callback";

    private static final Logger log = LoggerFactory.getLogger(PaymentCallbackService.class);

    private final ProcessedEventRepository processedEvents;
    private final PaymentRepository payments;
    private final PurchaseRepository purchases;
    private final LoadingService loadings;
    private final Clock clock;
    private final MeterRegistry meters;

    PaymentCallbackService(ProcessedEventRepository processedEvents, PaymentRepository payments,
                           PurchaseRepository purchases, LoadingService loadings, Clock clock,
                           MeterRegistry meters) {
        this.meters = meters;
        this.processedEvents = processedEvents;
        this.payments = payments;
        this.purchases = purchases;
        this.loadings = loadings;
        this.clock = clock;
    }

    /**
     * Aplica o resultado do simulador de pagamentos. Tudo acontece numa transação: registro do evento,
     * pagamento, compra, carregamento e evento da outbox. Uma falha em qualquer etapa desfaz todas,
     * inclusive o registro do evento, para que o simulador possa reenviar.
     */
    @Transactional
    public CallbackResult handle(UUID eventId, String providerReference, PaymentStatus result) {
        if (result == PaymentStatus.PENDING) {
            throw ApiException.unprocessable("INVALID_RESULT", "O resultado deve ser CONFIRMED ou DECLINED");
        }
        Instant now = clock.instant();

        if (!processedEvents.tryMarkProcessed(CONSUMER, eventId, now)) {
            log.info("Callback duplicado ignorado eventId={} reference={}", eventId, providerReference);
            return count(result, new CallbackResult(Outcome.DUPLICATE, currentStatus(providerReference)));
        }

        PaymentRepository.PaymentRow payment = payments.findByReference(providerReference)
                .orElseThrow(() -> ApiException.notFound("Pagamento", providerReference));
        Tracing.tag(Tracing.PURCHASE_ID, payment.purchaseId());

        if (!payments.completeIfPending(providerReference, result, now)) {
            PaymentStatus current = currentStatus(providerReference);
            log.warn("Callback para pagamento já finalizado ignorado eventId={} reference={} atual={} recebido={}",
                    eventId, providerReference, current, result);
            return count(result, new CallbackResult(Outcome.IGNORED, current));
        }

        if (result == PaymentStatus.CONFIRMED) {
            purchases.transition(payment.purchaseId(), PurchaseStatus.PENDING_PAYMENT, PurchaseStatus.PAID, now);
            UUID loadingId = loadings.requestLoading(payment.purchaseId(), now);
            log.atInfo().addKeyValue("purchase_id", payment.purchaseId()).addKeyValue("loading_id", loadingId)
                    .log("Pagamento confirmado purchaseId={} loadingId={}", payment.purchaseId(), loadingId);
        } else {
            purchases.transition(payment.purchaseId(), PurchaseStatus.PENDING_PAYMENT,
                    PurchaseStatus.PAYMENT_DECLINED, now);
            log.atInfo().addKeyValue("purchase_id", payment.purchaseId())
                    .log("Pagamento recusado purchaseId={}", payment.purchaseId());
        }
        return count(result, new CallbackResult(Outcome.APPLIED, result));
    }

    private CallbackResult count(PaymentStatus received, CallbackResult result) {
        meters.counter("transitflow.payment.callbacks", "result", received.name(), "outcome", result.outcome().name())
                .increment();
        return result;
    }

    private PaymentStatus currentStatus(String reference) {
        return payments.findByReference(reference).map(PaymentRepository.PaymentRow::status).orElse(null);
    }

    enum Outcome {
        APPLIED,
        DUPLICATE,
        IGNORED
    }

    record CallbackResult(Outcome outcome, PaymentStatus paymentStatus) {
    }
}
