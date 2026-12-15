package dev.transitflow.loading;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import dev.transitflow.shared.TransitFlowProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Executa as novas tentativas agendadas. Cada tentativa roda na sua própria transação. */
@Component
public class LoadingRetryScheduler {

    private static final Logger log = LoggerFactory.getLogger(LoadingRetryScheduler.class);

    private final LoadingRepository loadings;
    private final LoadingService service;
    private final Clock clock;
    private final int batchSize;

    LoadingRetryScheduler(LoadingRepository loadings, LoadingService service, Clock clock,
                          TransitFlowProperties properties) {
        this.loadings = loadings;
        this.service = service;
        this.clock = clock;
        this.batchSize = properties.loading().retryBatchSize();
    }

    @Scheduled(fixedDelayString = "${transitflow.loading.retry-poll-interval}")
    void poll() {
        runDueRetries();
    }

    public int runDueRetries() {
        List<UUID> due = loadings.findDueRetries(clock.instant(), batchSize);
        int processed = 0;
        for (UUID id : due) {
            try {
                if (service.attempt(id) != LoadingService.AttemptOutcome.SKIPPED) {
                    processed++;
                }
            } catch (RuntimeException e) {
                log.error("Erro inesperado ao tentar carregamento loadingId={}", id, e);
            }
        }
        return processed;
    }
}
