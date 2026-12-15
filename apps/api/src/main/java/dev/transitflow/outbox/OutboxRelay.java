package dev.transitflow.outbox;

import java.time.Clock;
import java.util.List;

import dev.transitflow.shared.TransitFlowProperties;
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
 * <p>Na primeira falha o lote é interrompido: quase sempre o broker está indisponível, e continuar
 * só acumularia timeouts. Os eventos ficam pendentes e são publicados quando o broker voltar.
 */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final OutboxRepository outbox;
    private final EventPublisher publisher;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final int batchSize;

    OutboxRelay(OutboxRepository outbox, EventPublisher publisher, PlatformTransactionManager transactionManager,
                Clock clock, TransitFlowProperties properties) {
        this.outbox = outbox;
        this.publisher = publisher;
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
        this.batchSize = properties.outbox().batchSize();
    }

    @Scheduled(fixedDelayString = "${transitflow.outbox.poll-interval}")
    void poll() {
        relayBatch();
    }

    /** @return quantidade de eventos publicados neste lote */
    public int relayBatch() {
        Integer published = transaction.execute(status -> {
            List<OutboxEvent> events = outbox.lockUnpublished(batchSize);
            int ok = 0;
            for (OutboxEvent event : events) {
                try {
                    publisher.publish(event);
                } catch (RuntimeException e) {
                    log.warn("Falha ao publicar evento id={} type={} eventId={} pendentes_no_lote={}: {}",
                            event.id(), event.eventType(), event.eventId(), events.size() - ok, e.getMessage());
                    outbox.markFailed(event.id(), e.toString());
                    break;
                }
                outbox.markPublished(event.id(), clock.instant());
                ok++;
            }
            return ok;
        });
        return published == null ? 0 : published;
    }
}
