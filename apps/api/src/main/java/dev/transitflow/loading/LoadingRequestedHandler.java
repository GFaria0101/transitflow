package dev.transitflow.loading;

import java.time.Clock;

import dev.transitflow.outbox.EventHandler;
import dev.transitflow.outbox.OutboxEvent;
import dev.transitflow.outbox.ProcessedEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Consumidor do evento {@code LoadingRequested}. Na fase 5 vira um listener do broker. */
@Component
class LoadingRequestedHandler implements EventHandler {

    static final String CONSUMER = "loading-processor";

    private static final Logger log = LoggerFactory.getLogger(LoadingRequestedHandler.class);

    private final ProcessedEventRepository processedEvents;
    private final LoadingService loadings;
    private final Clock clock;

    LoadingRequestedHandler(ProcessedEventRepository processedEvents, LoadingService loadings, Clock clock) {
        this.processedEvents = processedEvents;
        this.loadings = loadings;
        this.clock = clock;
    }

    @Override
    public String eventType() {
        return LoadingService.LOADING_REQUESTED;
    }

    @Override
    public void handle(OutboxEvent event) {
        if (!processedEvents.tryMarkProcessed(CONSUMER, event.eventId(), clock.instant())) {
            log.info("Evento repetido ignorado eventId={} loadingId={}", event.eventId(), event.aggregateId());
            return;
        }
        loadings.attempt(event.aggregateId());
    }
}
