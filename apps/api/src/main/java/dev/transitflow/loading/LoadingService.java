package dev.transitflow.loading;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import dev.transitflow.audit.AuditRepository;
import dev.transitflow.outbox.OutboxRepository;
import dev.transitflow.purchase.PurchaseRepository;
import dev.transitflow.purchase.PurchaseStatus;
import dev.transitflow.shared.ApiException;
import dev.transitflow.shared.Tracing;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lado da API no carregamento: cria a solicitação e permite o reprocessamento pelo suporte.
 * A execução acontece no {@code loading-processor} (ADR 0006).
 */
@Service
public class LoadingService {

    public static final String LOADING_REQUESTED = "LoadingRequested";

    private static final Logger log = LoggerFactory.getLogger(LoadingService.class);

    private final LoadingRepository loadings;
    private final PurchaseRepository purchases;
    private final OutboxRepository outbox;
    private final AuditRepository audit;
    private final Clock clock;

    LoadingService(LoadingRepository loadings, PurchaseRepository purchases, OutboxRepository outbox,
                   AuditRepository audit, Clock clock) {
        this.loadings = loadings;
        this.purchases = purchases;
        this.outbox = outbox;
        this.audit = audit;
        this.clock = clock;
    }

    /**
     * Cria o carregamento e o evento {@code LoadingRequested} na transação de quem chamou
     * (confirmação do pagamento). Ver ADR 0004.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID requestLoading(UUID purchaseId, Instant now) {
        UUID loadingId = loadings.insert(purchaseId, now);
        Tracing.tag(Tracing.LOADING_ID, loadingId);
        String payload = "{\"loadingId\":\"%s\",\"purchaseId\":\"%s\"}".formatted(loadingId, purchaseId);
        outbox.append(LOADING_REQUESTED, loadingId, payload, now);
        return loadingId;
    }

    /**
     * Reprocessamento manual pelo suporte. O carregamento volta para {@code RETRY_SCHEDULED} com
     * execução imediata e o agendador do processador o retoma. A auditoria é gravada na mesma transação.
     */
    @Transactional
    public Loading reprocess(UUID loadingId, String actor, String reason) {
        Instant now = clock.instant();
        Loading loading = loadings.findById(loadingId)
                .orElseThrow(() -> ApiException.notFound("Carregamento", loadingId));
        if (!loadings.resetForReprocess(loadingId, now)) {
            throw ApiException.conflict("LOADING_NOT_FAILED",
                    "Só carregamentos FAILED podem ser reprocessados (atual: " + loading.status() + ")");
        }
        purchases.transition(loading.purchaseId(), PurchaseStatus.LOADING_FAILED, PurchaseStatus.PAID, now);
        audit.record(actor, "LOADING_REPROCESS_REQUESTED", "LOADING", loadingId, reason, now);
        Tracing.tag(Tracing.LOADING_ID, loadingId);
        Tracing.tag(Tracing.PURCHASE_ID, loading.purchaseId());
        log.atInfo().addKeyValue("loading_id", loadingId).addKeyValue("purchase_id", loading.purchaseId())
                .addKeyValue("actor", actor).log("Reprocessamento solicitado loadingId={} actor={}", loadingId, actor);
        return loadings.findById(loadingId).orElseThrow();
    }
}
