package dev.transitflow.processor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Executa as tentativas de carregamento. Falhas do sistema de cartões são tratadas aqui, como regra
 * de negócio: novas tentativas agendadas no banco e, no limite, {@code FAILED} para o suporte.
 */
@Service
public class LoadingProcessor {

    private static final Logger log = LoggerFactory.getLogger(LoadingProcessor.class);

    private final LoadingRepository loadings;
    private final CardSystem cardSystem;
    private final Clock clock;
    private final ProcessorProperties.Loading config;

    LoadingProcessor(LoadingRepository loadings, CardSystem cardSystem, Clock clock, ProcessorProperties properties) {
        this.loadings = loadings;
        this.cardSystem = cardSystem;
        this.clock = clock;
        this.config = properties.loading();
    }

    /**
     * Executa uma tentativa. Seguro para chamar mais de uma vez para o mesmo carregamento.
     *
     * @throws IllegalStateException se o carregamento não existir (mensagem inválida, vai para a DLQ)
     */
    @Transactional
    public Outcome attempt(UUID loadingId) {
        Instant now = clock.instant();
        LoadingState loading = loadings.lockForAttempt(loadingId).orElse(null);
        if (loading == null) {
            if (!loadings.exists(loadingId)) {
                throw new IllegalStateException("Carregamento inexistente: " + loadingId);
            }
            return Outcome.SKIPPED; // outro worker está com ele
        }
        if (loading.status() == LoadingStatus.COMPLETED || loading.status() == LoadingStatus.FAILED) {
            return Outcome.SKIPPED;
        }
        if (loading.status() == LoadingStatus.RETRY_SCHEDULED && loading.nextAttemptAt().isAfter(now)) {
            return Outcome.SKIPPED;
        }

        int attempts = loading.attempts() + 1;
        if (!"ACTIVE".equals(loading.cardStatus())) {
            fail(loading, attempts, "CARD_BLOCKED: cartão " + loading.cardNumber() + " não está ativo", now);
            return Outcome.FAILED;
        }

        try {
            cardSystem.load(loading.cardNumber(), loading.productCode(), loading.purchaseId());
        } catch (CardSystemUnavailableException e) {
            if (attempts >= config.maxAttempts()) {
                fail(loading, attempts, "RETRIES_EXHAUSTED: " + e.getMessage(), now);
                return Outcome.FAILED;
            }
            Instant next = now.plus(backoff(attempts));
            loadings.scheduleRetry(loading.id(), attempts, next, e.getMessage(), now);
            log.warn("Falha temporária no carregamento loadingId={} tentativa={} próxima={}",
                    loading.id(), attempts, next);
            return Outcome.RETRY_SCHEDULED;
        }

        Instant validUntil = loading.validityDays() == null ? null : now.plus(Duration.ofDays(loading.validityDays()));
        loadings.addLoadedProduct(loading, validUntil, now);
        loadings.markCompleted(loading.id(), attempts, now);
        loadings.transitionPurchase(loading.purchaseId(), "PAID", "COMPLETED", now);
        log.info("Carregamento concluído loadingId={} purchaseId={} tentativas={}",
                loading.id(), loading.purchaseId(), attempts);
        return Outcome.COMPLETED;
    }

    Duration backoff(int attempts) {
        long factor = 1L << Math.min(attempts - 1, 20);
        Duration delay = config.retryBaseDelay().multipliedBy(factor);
        return delay.compareTo(config.retryMaxDelay()) > 0 ? config.retryMaxDelay() : delay;
    }

    private void fail(LoadingState loading, int attempts, String error, Instant now) {
        loadings.markFailed(loading.id(), attempts, error, now);
        loadings.transitionPurchase(loading.purchaseId(), "PAID", "LOADING_FAILED", now);
        log.error("Carregamento falhou loadingId={} purchaseId={} tentativas={} erro={}",
                loading.id(), loading.purchaseId(), attempts, error);
    }

    public enum Outcome {
        COMPLETED,
        RETRY_SCHEDULED,
        FAILED,
        SKIPPED
    }
}
