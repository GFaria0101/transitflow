package dev.transitflow.processor;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.Test;

class LoadingBackoffTest {

    private final LoadingProcessor processor = new LoadingProcessor(null, null, null,
            new ProcessorProperties(new ProcessorProperties.Loading(5, Duration.ofSeconds(2), Duration.ofSeconds(30),
                    Duration.ofSeconds(1), 20), null), new io.micrometer.core.instrument.simple.SimpleMeterRegistry());

    @Test
    void delayDoublesOnEachAttempt() {
        assertThat(processor.backoff(1)).isEqualTo(Duration.ofSeconds(2));
        assertThat(processor.backoff(2)).isEqualTo(Duration.ofSeconds(4));
        assertThat(processor.backoff(3)).isEqualTo(Duration.ofSeconds(8));
    }

    @Test
    void delayIsCapped() {
        assertThat(processor.backoff(5)).isEqualTo(Duration.ofSeconds(30));
        assertThat(processor.backoff(60)).isEqualTo(Duration.ofSeconds(30));
    }
}
