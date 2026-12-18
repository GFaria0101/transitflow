package dev.transitflow.outbox;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

import dev.transitflow.shared.Tracing;
import dev.transitflow.shared.TransitFlowProperties;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.context.Scope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Publica os eventos gravados na outbox. A entrega é "pelo menos uma vez": se a aplicação cair
 * depois do ack do broker e antes de marcar o evento, ele é publicado de novo e o consumidor descarta.
 *
 * <p>Na primeira falha o lote é interrompido: quase sempre o broker está indisponível. Depois de
 * falhas consecutivas o relay espera cada vez mais entre os ciclos ({@link PublishBackoff}), para
 * não inundar o log nem o broker que está voltando. Os eventos continuam pendentes no banco.
 */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final OutboxRepository outbox;
    private final EventPublisher publisher;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final int batchSize;
    private final PublishBackoff backoff;
    private final Counter publishedCounter;
    private final Counter failedCounter;

    OutboxRelay(OutboxRepository outbox, EventPublisher publisher, PlatformTransactionManager transactionManager,
                Clock clock, TransitFlowProperties properties, MeterRegistry meters) {
        this.outbox = outbox;
        this.publisher = publisher;
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
        this.batchSize = properties.outbox().batchSize();
        this.backoff = new PublishBackoff(clock, properties.outbox().retryBaseDelay(),
                properties.outbox().retryMaxDelay());
        this.publishedCounter = Counter.builder("transitflow.outbox.publications").tag("outcome", "published")
                .description("Eventos da outbox enviados ao broker").register(meters);
        this.failedCounter = Counter.builder("transitflow.outbox.publications").tag("outcome", "failed")
                .description("Eventos da outbox enviados ao broker").register(meters);
    }

    @Scheduled(fixedDelayString = "${transitflow.outbox.poll-interval}")
    void poll() {
        if (backoff.shouldAttempt()) {
            relayBatch();
        }
    }

    /** @return quantidade de eventos publicados neste lote */
    public int relayBatch() {
        Integer published = transaction.execute(status -> {
            List<OutboxEvent> events = outbox.lockUnpublished(batchSize);
            int ok = 0;
            for (OutboxEvent event : events) {
                try {
                    publishTraced(event);
                } catch (RuntimeException e) {
                    failedCounter.increment();
                    outbox.markFailed(event.id(), e.toString());
                    Duration wait = backoff.recordFailure();
                    log.warn("Falha ao publicar evento id={} type={} eventId={} falhas_consecutivas={} "
                                    + "próxima_tentativa_em={}: {}", event.id(), event.eventType(), event.eventId(),
                            backoff.consecutiveFailures(), wait, e.getMessage());
                    return ok;
                }
                outbox.markPublished(event.id(), clock.instant());
                publishedCounter.increment();
                int previousFailures = backoff.recordSuccess();
                if (previousFailures > 0) {
                    log.info("Publicação retomada depois de {} falhas consecutivas", previousFailures);
                }
                ok++;
            }
            return ok;
        });
        return published == null ? 0 : published;
    }

    /**
     * Publica dentro de um span filho do trace que gravou o evento. O agente do OpenTelemetry injeta
     * esse contexto nos cabeçalhos da mensagem, e o consumo continua no mesmo trace.
     */
    private void publishTraced(OutboxEvent event) {
        Span span = Tracing.tracer().spanBuilder("outbox publish " + event.eventType())
                .setParent(Tracing.contextFrom(event.traceParent()))
                .setSpanKind(SpanKind.INTERNAL)
                .setAttribute("messaging.message.id", event.eventId().toString())
                .setAttribute("transitflow.aggregate_id", event.aggregateId().toString())
                .startSpan();
        try (Scope ignored = span.makeCurrent()) {
            publisher.publish(event);
        } catch (RuntimeException e) {
            span.recordException(e);
            span.setStatus(StatusCode.ERROR, e.getMessage());
            throw e;
        } finally {
            span.end();
        }
    }
}
