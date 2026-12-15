package dev.transitflow.shared;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("transitflow")
public record TransitFlowProperties(Outbox outbox, Workers workers) {

    /**
     * @param confirmTimeout tempo máximo de espera pela confirmação do broker para cada evento
     */
    public record Outbox(Duration pollInterval, int batchSize, Duration confirmTimeout) {
    }

    public record Workers(boolean enabled) {
    }
}
