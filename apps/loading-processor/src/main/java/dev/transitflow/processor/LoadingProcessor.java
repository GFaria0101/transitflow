package dev.transitflow.processor;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.context.Scope;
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
    private final MeterRegistry meters;

    LoadingProcessor(LoadingRepository loadings, CardSystem cardSystem, Clock clock, ProcessorProperties properties,
                     MeterRegistry meters) {
        this.meters = meters;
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
        Tracing.tag(Tracing.LOADING_ID, loadingId);
        Outcome outcome = doAttempt(loadingId);
        Span.current().setAttribute("transitflow.loading.outcome", outcome.name());
        if (outcome != Outcome.SKIPPED) {
            meters.counter("transitflow.loading.attempts", "outcome", outcome.name()).increment();
        }
        return outcome;
    }

    private Outcome doAttempt(UUID loadingId) {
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

        Tracing.tag(Tracing.PURCHASE_ID, loading.purchaseId());
        int attempts = loading.attempts() + 1;
        Span.current().setAttribute("transitflow.loading.attempt", attempts);
        if (!"ACTIVE".equals(loading.cardStatus())) {
            fail(loading, attempts, "CARD_BLOCKED: cartão " + loading.cardNumber() + " não está ativo", now);
            return Outcome.FAILED;
        }

        try {
            loadOnCard(loading, attempts);
        } catch (CardSystemUnavailableException e) {
            if (attempts >= config.maxAttempts()) {
                fail(loading, attempts, "RETRIES_EXHAUSTED: " + e.getMessage(), now);
                return Outcome.FAILED;
            }
            Instant next = now.plus(backoff(attempts));
            loadings.scheduleRetry(loading.id(), attempts, next, e.getMessage(), now);
            log.atWarn().addKeyValue("loading_id", loading.id()).addKeyValue("purchase_id", loading.purchaseId())
                    .addKeyValue("attempt", attempts)
                    .log("Falha temporária no carregamento loadingId={} tentativa={} próxima={}", loading.id(), attempts, next);
            return Outcome.RETRY_SCHEDULED;
        }

        Instant validUntil = loading.validityDays() == null ? null : now.plus(Duration.ofDays(loading.validityDays()));
        loadings.addLoadedProduct(loading, validUntil, now);
        loadings.markCompleted(loading.id(), attempts, now);
        loadings.transitionPurchase(loading.purchaseId(), "PAID", "COMPLETED", now);
        meters.timer("transitflow.loading.completion").record(Duration.between(loading.createdAt(), now));
        log.atInfo().addKeyValue("loading_id", loading.id()).addKeyValue("purchase_id", loading.purchaseId())
                .addKeyValue("attempt", attempts)
                .log("Carregamento concluído loadingId={} purchaseId={} tentativas={}", loading.id(), loading.purchaseId(),
                        attempts);
        return Outcome.COMPLETED;
    }

    /** Chamada ao sistema de cartões num span próprio, com a duração e o resultado medidos. */
    private void loadOnCard(LoadingState loading, int attempts) {
        Span span = Tracing.tracer().spanBuilder("card-system load")
                .setSpanKind(SpanKind.CLIENT)
                .setAttribute(Tracing.LOADING_ID, loading.id().toString())
                .setAttribute(Tracing.PURCHASE_ID, loading.purchaseId().toString())
                .setAttribute("transitflow.loading.attempt", attempts)
                .setAttribute("transitflow.product", loading.productCode())
                .startSpan();
        Timer.Sample sample = Timer.start(meters);
        String result = "ok";
        try (Scope ignored = span.makeCurrent()) {
            cardSystem.load(loading.cardNumber(), loading.productCode(), loading.purchaseId());
        } catch (RuntimeException e) {
            result = "unavailable";
            span.recordException(e);
            span.setStatus(StatusCode.ERROR, e.getMessage());
            throw e;
        } finally {
            sample.stop(meters.timer("transitflow.cardsystem.calls", "result", result));
            span.end();
        }
    }

    Duration backoff(int attempts) {
        long factor = 1L << Math.min(attempts - 1, 20);
        Duration delay = config.retryBaseDelay().multipliedBy(factor);
        return delay.compareTo(config.retryMaxDelay()) > 0 ? config.retryMaxDelay() : delay;
    }

    private void fail(LoadingState loading, int attempts, String error, Instant now) {
        loadings.markFailed(loading.id(), attempts, error, now);
        loadings.transitionPurchase(loading.purchaseId(), "PAID", "LOADING_FAILED", now);
        log.atError().addKeyValue("loading_id", loading.id()).addKeyValue("purchase_id", loading.purchaseId())
                .addKeyValue("attempt", attempts)
                .log("Carregamento falhou loadingId={} purchaseId={} tentativas={} erro={}", loading.id(),
                        loading.purchaseId(), attempts, error);
    }

    public enum Outcome {
        COMPLETED,
        RETRY_SCHEDULED,
        FAILED,
        SKIPPED
    }
}
