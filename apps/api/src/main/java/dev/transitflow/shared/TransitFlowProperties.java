package dev.transitflow.shared;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("transitflow")
public record TransitFlowProperties(Outbox outbox, Workers workers) {

    /**
     * @param confirmTimeout tempo máximo de espera pela confirmação do broker para cada evento
     * @param retryBaseDelay espera depois da primeira falha de publicação; dobra a cada falha seguida
     * @param retryMaxDelay  teto da espera entre tentativas de publicação
     */
    public record Outbox(Duration pollInterval, int batchSize, Duration confirmTimeout,
                         Duration retryBaseDelay, Duration retryMaxDelay) {
    }

    public record Workers(boolean enabled) {
    }
}
