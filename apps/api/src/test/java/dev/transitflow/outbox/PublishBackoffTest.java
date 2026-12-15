package dev.transitflow.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

class PublishBackoffTest {

    private final MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
    private final PublishBackoff backoff = new PublishBackoff(clock, Duration.ofSeconds(1), Duration.ofSeconds(30));

    @Test
    void attemptsImmediatelyWhileThereAreNoFailures() {
        assertThat(backoff.shouldAttempt()).isTrue();
    }

    @Test
    void waitDoublesAfterEachConsecutiveFailureUpToTheCap() {
        assertThat(backoff.recordFailure()).isEqualTo(Duration.ofSeconds(1));
        assertThat(backoff.recordFailure()).isEqualTo(Duration.ofSeconds(2));
        assertThat(backoff.recordFailure()).isEqualTo(Duration.ofSeconds(4));
        for (int i = 0; i < 10; i++) {
            backoff.recordFailure();
        }
        assertThat(backoff.recordFailure()).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void skipsCyclesUntilTheWaitIsOver() {
        backoff.recordFailure();
        backoff.recordFailure(); // espera de 2 s

        clock.advance(Duration.ofMillis(1_999));
        assertThat(backoff.shouldAttempt()).isFalse();
        clock.advance(Duration.ofMillis(1));
        assertThat(backoff.shouldAttempt()).isTrue();
    }

    @Test
    void successResetsTheWait() {
        backoff.recordFailure();
        backoff.recordFailure();

        assertThat(backoff.recordSuccess()).isEqualTo(2);
        assertThat(backoff.shouldAttempt()).isTrue();
        assertThat(backoff.recordFailure()).isEqualTo(Duration.ofSeconds(1));
    }

    private static final class MutableClock extends Clock {

        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
