package dev.transitflow.outbox;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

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
 * <p>Cada lote é enviado de uma vez e só depois o relay espera as confirmações, na ordem. Um evento
 * só é marcado como publicado depois do ack dele. Na primeira falha o lote é interrompido: quase
 * sempre o broker está indisponível. Depois de falhas consecutivas o relay espera cada vez mais entre
 * os ciclos ({@link PublishBackoff}), para não inundar o log nem o broker que está voltando. Os
 * eventos continuam pendentes no banco.
 *
 * <p>Se o lote vem cheio, há mais eventos esperando: o mesmo ciclo busca o próximo lote em vez de
 * aguardar o intervalo, até {@link #MAX_BATCHES_PER_CYCLE} lotes.
 */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    /** Limita um ciclo para o relay não ocupar a thread de agendamento indefinidamente. */
    static final int MAX_BATCHES_PER_CYCLE = 20;

    private final OutboxRepository outbox;
    private final EventPublisher publisher;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final int batchSize;
    private final Duration confirmTimeout;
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
        this.confirmTimeout = properties.outbox().confirmTimeout();
        this.backoff = new PublishBackoff(clock, properties.outbox().retryBaseDelay(),
                properties.outbox().retryMaxDelay());
        this.publishedCounter = Counter.builder("transitflow.outbox.publications").tag("outcome", "published")
                .description("Eventos da outbox enviados ao broker").register(meters);
        this.failedCounter = Counter.builder("transitflow.outbox.publications").tag("outcome", "failed")
                .description("Eventos da outbox enviados ao broker").register(meters);
    }

    @Scheduled(fixedDelayString = "${transitflow.outbox.poll-interval}")
    void poll() {
        for (int batch = 0; batch < MAX_BATCHES_PER_CYCLE && backoff.shouldAttempt(); batch++) {
            if (relayBatch() < batchSize) {
                return;
            }
        }
    }

    /** @return quantidade de eventos publicados neste lote */
    public int relayBatch() {
        Integer published = transaction.execute(status -> {
            List<OutboxEvent> events = outbox.lockUnpublished(batchSize);
            List<CompletableFuture<Void>> confirmations = new ArrayList<>(events.size());
            for (OutboxEvent event : events) {
                confirmations.add(sendTraced(event));
            }
            int ok = 0;
            for (int i = 0; i < events.size(); i++) {
                OutboxEvent event = events.get(i);
                try {
                    await(confirmations.get(i));
                } catch (EventPublishException e) {
                    failedCounter.increment();
                    outbox.markFailed(event.id(), e.toString());
                    Duration wait = backoff.recordFailure();
                    log.warn("Falha ao publicar evento id={} type={} eventId={} falhas_consecutivas={} "
                                    + "próxima_tentativa_em={}: {}", event.id(), event.eventType(), event.eventId(),
                            backoff.consecutiveFailures(), wait, e.getMessage());
                    // Os seguintes ficam pendentes; se o broker os recebeu, o consumidor descarta a repetição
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

    private void await(CompletableFuture<Void> confirmation) {
        try {
            confirmation.get(confirmTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new EventPublishException("Publicação interrompida", e);
        } catch (TimeoutException e) {
            throw new EventPublishException("Sem confirmação do broker em " + confirmTimeout, e);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof EventPublishException publishFailure) {
                throw publishFailure;
            }
            throw new EventPublishException("Falha na publicação: " + e.getCause(), e.getCause());
        }
    }

    /**
     * Envia dentro de um span filho do trace que gravou o evento. O agente do OpenTelemetry injeta
     * esse contexto nos cabeçalhos da mensagem, e o consumo continua no mesmo trace. O span termina
     * com a confirmação do broker.
     */
    private CompletableFuture<Void> sendTraced(OutboxEvent event) {
        Span span = Tracing.tracer().spanBuilder("outbox publish " + event.eventType())
                .setParent(Tracing.contextFrom(event.traceParent()))
                .setSpanKind(SpanKind.INTERNAL)
                .setAttribute("messaging.message.id", event.eventId().toString())
                .setAttribute("transitflow.aggregate_id", event.aggregateId().toString())
                .startSpan();
        CompletableFuture<Void> confirmation;
        try (Scope ignored = span.makeCurrent()) {
            confirmation = publisher.send(event);
        } catch (RuntimeException e) {
            confirmation = CompletableFuture.failedFuture(e instanceof EventPublishException publishFailure
                    ? publishFailure : new EventPublishException("Falha na publicação: " + e, e));
        }
        return confirmation.whenComplete((ignored, failure) -> {
            if (failure != null) {
                span.recordException(failure);
                span.setStatus(StatusCode.ERROR, failure.getMessage());
            }
            span.end();
        });
    }
}
