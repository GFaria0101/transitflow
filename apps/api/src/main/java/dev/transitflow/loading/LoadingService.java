package dev.transitflow.loading;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import dev.transitflow.audit.AuditRepository;
import dev.transitflow.card.Card;
import dev.transitflow.card.CardRepository;
import dev.transitflow.card.CardStatus;
import dev.transitflow.card.LoadedProductRepository;
import dev.transitflow.catalog.Product;
import dev.transitflow.catalog.ProductRepository;
import dev.transitflow.outbox.OutboxRepository;
import dev.transitflow.purchase.Purchase;
import dev.transitflow.purchase.PurchaseRepository;
import dev.transitflow.purchase.PurchaseStatus;
import dev.transitflow.shared.ApiException;
import dev.transitflow.shared.TransitFlowProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LoadingService {

    public static final String LOADING_REQUESTED = "LoadingRequested";

    private static final Logger log = LoggerFactory.getLogger(LoadingService.class);

    private final LoadingRepository loadings;
    private final PurchaseRepository purchases;
    private final CardRepository cards;
    private final ProductRepository products;
    private final LoadedProductRepository loadedProducts;
    private final OutboxRepository outbox;
    private final AuditRepository audit;
    private final CardSystem cardSystem;
    private final Clock clock;
    private final TransitFlowProperties.Loading config;

    LoadingService(LoadingRepository loadings, PurchaseRepository purchases, CardRepository cards,
                   ProductRepository products, LoadedProductRepository loadedProducts, OutboxRepository outbox,
                   AuditRepository audit, CardSystem cardSystem, Clock clock, TransitFlowProperties properties) {
        this.loadings = loadings;
        this.purchases = purchases;
        this.cards = cards;
        this.products = products;
        this.loadedProducts = loadedProducts;
        this.outbox = outbox;
        this.audit = audit;
        this.cardSystem = cardSystem;
        this.clock = clock;
        this.config = properties.loading();
    }

    /**
     * Cria o carregamento e o evento {@code LoadingRequested} na transação de quem chamou
     * (confirmação do pagamento). Ver ADR 0004.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID requestLoading(UUID purchaseId, Instant now) {
        UUID loadingId = loadings.insert(purchaseId, now);
        String payload = "{\"loadingId\":\"%s\",\"purchaseId\":\"%s\"}".formatted(loadingId, purchaseId);
        outbox.append(LOADING_REQUESTED, loadingId, payload, now);
        return loadingId;
    }

    /** Executa uma tentativa de carregamento. Seguro para chamar mais de uma vez. */
    @Transactional
    public AttemptOutcome attempt(UUID loadingId) {
        Instant now = clock.instant();
        Loading loading = loadings.lockForAttempt(loadingId).orElse(null);
        if (loading == null) {
            return AttemptOutcome.SKIPPED; // outro worker está com ele
        }
        if (loading.status() == LoadingStatus.COMPLETED || loading.status() == LoadingStatus.FAILED) {
            return AttemptOutcome.SKIPPED;
        }
        if (loading.status() == LoadingStatus.RETRY_SCHEDULED && loading.nextAttemptAt().isAfter(now)) {
            return AttemptOutcome.SKIPPED;
        }

        Purchase purchase = purchases.findById(loading.purchaseId()).orElseThrow();
        Card card = cards.findById(purchase.cardId()).orElseThrow();
        Product product = products.findById(purchase.productId()).orElseThrow();
        int attempts = loading.attempts() + 1;

        if (card.status() != CardStatus.ACTIVE) {
            fail(loading, attempts, "CARD_BLOCKED: cartão " + card.number() + " não está ativo", now);
            return AttemptOutcome.FAILED;
        }

        try {
            cardSystem.load(card.number(), product.code(), purchase.id());
        } catch (CardSystemUnavailableException e) {
            if (attempts >= config.maxAttempts()) {
                fail(loading, attempts, "RETRIES_EXHAUSTED: " + e.getMessage(), now);
                return AttemptOutcome.FAILED;
            }
            Instant next = now.plus(backoff(attempts));
            loadings.scheduleRetry(loading.id(), attempts, next, e.getMessage(), now);
            log.warn("Falha temporária no carregamento loadingId={} tentativa={} próxima={}",
                    loading.id(), attempts, next);
            return AttemptOutcome.RETRY_SCHEDULED;
        }

        Instant validUntil = product.validityDays() == null ? null : now.plus(Duration.ofDays(product.validityDays()));
        loadedProducts.addIfAbsent(card.id(), product.id(), purchase.id(), now, validUntil, product.trips(), now);
        loadings.markCompleted(loading.id(), attempts, now);
        purchases.transition(purchase.id(), PurchaseStatus.PAID, PurchaseStatus.COMPLETED, now);
        log.info("Carregamento concluído loadingId={} purchaseId={} tentativas={}",
                loading.id(), purchase.id(), attempts);
        return AttemptOutcome.COMPLETED;
    }

    /** Reprocessamento manual pelo suporte, registrado na auditoria na mesma transação. */
    @Transactional
    public Loading reprocess(UUID loadingId, String actor, String reason) {
        Instant now = clock.instant();
        Loading loading = loadings.findById(loadingId).orElseThrow(() -> ApiException.notFound("Carregamento", loadingId));
        if (!loadings.resetForReprocess(loadingId, now)) {
            throw ApiException.conflict("LOADING_NOT_FAILED",
                    "Só carregamentos FAILED podem ser reprocessados (atual: " + loading.status() + ")");
        }
        purchases.transition(loading.purchaseId(), PurchaseStatus.LOADING_FAILED, PurchaseStatus.PAID, now);
        audit.record(actor, "LOADING_REPROCESS_REQUESTED", "LOADING", loadingId, reason, now);
        log.info("Reprocessamento solicitado loadingId={} actor={}", loadingId, actor);
        return loadings.findById(loadingId).orElseThrow();
    }

    Duration backoff(int attempts) {
        long factor = 1L << Math.min(attempts - 1, 20);
        Duration delay = config.retryBaseDelay().multipliedBy(factor);
        return delay.compareTo(config.retryMaxDelay()) > 0 ? config.retryMaxDelay() : delay;
    }

    private void fail(Loading loading, int attempts, String error, Instant now) {
        loadings.markFailed(loading.id(), attempts, error, now);
        purchases.transition(loading.purchaseId(), PurchaseStatus.PAID, PurchaseStatus.LOADING_FAILED, now);
        log.error("Carregamento falhou loadingId={} purchaseId={} tentativas={} erro={}",
                loading.id(), loading.purchaseId(), attempts, error);
    }

    public enum AttemptOutcome {
        COMPLETED,
        RETRY_SCHEDULED,
        FAILED,
        SKIPPED
    }
}
