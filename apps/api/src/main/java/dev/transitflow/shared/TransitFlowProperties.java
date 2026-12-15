package dev.transitflow.shared;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("transitflow")
public record TransitFlowProperties(Outbox outbox, Loading loading, CardSystem cardSystem, Workers workers) {

    public record Outbox(Duration pollInterval, int batchSize) {
    }

    public record Loading(int maxAttempts, Duration retryBaseDelay, Duration retryMaxDelay,
                          Duration retryPollInterval, int retryBatchSize) {
    }

    public record CardSystem(double failureRate) {
    }

    public record Workers(boolean enabled) {
    }
}
