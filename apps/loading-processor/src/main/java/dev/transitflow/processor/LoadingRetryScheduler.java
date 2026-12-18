package dev.transitflow.processor;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.context.Scope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Executa as novas tentativas agendadas no banco, inclusive as pedidas pelo suporte.
 * Cada tentativa roda na sua própria transação.
 */
@Component
class LoadingRetryScheduler {

    private static final Logger log = LoggerFactory.getLogger(LoadingRetryScheduler.class);

    private final LoadingRepository loadings;
    private final LoadingProcessor processor;
    private final Clock clock;
    private final int batchSize;

    LoadingRetryScheduler(LoadingRepository loadings, LoadingProcessor processor, Clock clock,
                          ProcessorProperties properties) {
        this.loadings = loadings;
        this.processor = processor;
        this.clock = clock;
        this.batchSize = properties.loading().retryBatchSize();
    }

    @Scheduled(fixedDelayString = "${transitflow.loading.retry-poll-interval}")
    void poll() {
        List<UUID> due = loadings.findDueRetries(clock.instant(), batchSize);
        for (UUID id : due) {
            // Nova tentativa agendada: começa um trace próprio, encontrado pelo id do carregamento
            Span span = Tracing.tracer().spanBuilder("loading retry")
                    .setAttribute(Tracing.LOADING_ID, id.toString())
                    .startSpan();
            try (Scope ignored = span.makeCurrent()) {
                processor.attempt(id);
            } catch (RuntimeException e) {
                span.recordException(e);
                span.setStatus(StatusCode.ERROR, e.getMessage());
                log.atError().addKeyValue("loading_id", id).setCause(e)
                        .log("Erro inesperado ao tentar carregamento loadingId={}", id);
            } finally {
                span.end();
            }
        }
    }
}
