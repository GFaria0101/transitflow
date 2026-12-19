package dev.transitflow.processor;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("transitflow")
public record ProcessorProperties(Loading loading, CardSystem cardSystem) {

    public record Loading(int maxAttempts, Duration retryBaseDelay, Duration retryMaxDelay,
                          Duration retryPollInterval, int retryBatchSize) {
    }

    public record CardSystem(double failureRate, int failuresPerLoading) {
    }
}
