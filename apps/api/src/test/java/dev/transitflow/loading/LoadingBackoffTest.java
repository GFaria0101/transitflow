package dev.transitflow.loading;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import dev.transitflow.shared.TransitFlowProperties;
import org.junit.jupiter.api.Test;

class LoadingBackoffTest {

    private final LoadingService service = new LoadingService(null, null, null, null, null, null, null, null, null,
            new TransitFlowProperties(null,
                    new TransitFlowProperties.Loading(5, Duration.ofSeconds(2), Duration.ofSeconds(30),
                            Duration.ofSeconds(1), 20),
                    null, null));

    @Test
    void delayDoublesOnEachAttempt() {
        assertThat(service.backoff(1)).isEqualTo(Duration.ofSeconds(2));
        assertThat(service.backoff(2)).isEqualTo(Duration.ofSeconds(4));
        assertThat(service.backoff(3)).isEqualTo(Duration.ofSeconds(8));
    }

    @Test
    void delayIsCapped() {
        assertThat(service.backoff(5)).isEqualTo(Duration.ofSeconds(30));
        assertThat(service.backoff(60)).isEqualTo(Duration.ofSeconds(30));
    }
}
