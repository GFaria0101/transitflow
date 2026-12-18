package dev.transitflow.processor;

import java.time.Clock;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Deduplicação por {@code eventId} e tentativa de carregamento na mesma transação. */
@Service
class LoadingRequestedHandler {

    static final String CONSUMER = "loading-processor";

    private static final Logger log = LoggerFactory.getLogger(LoadingRequestedHandler.class);

    private final ProcessedEventRepository processedEvents;
    private final LoadingProcessor processor;
    private final Clock clock;

    LoadingRequestedHandler(ProcessedEventRepository processedEvents, LoadingProcessor processor, Clock clock) {
        this.processedEvents = processedEvents;
        this.processor = processor;
        this.clock = clock;
    }

    @Transactional
    public void handle(UUID eventId, UUID loadingId) {
        if (!processedEvents.tryMarkProcessed(CONSUMER, eventId, clock.instant())) {
            log.atInfo().addKeyValue("loading_id", loadingId).addKeyValue("event_id", eventId)
                    .log("Evento repetido ignorado eventId={} loadingId={}", eventId, loadingId);
            return;
        }
        processor.attempt(loadingId);
    }
}
