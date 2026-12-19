package dev.transitflow.processor;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;

import org.junit.jupiter.api.Test;

class SimulatedCardSystemTest {

    private static SimulatedCardSystem cardSystem(double failureRate, int failuresPerLoading) {
        return new SimulatedCardSystem(new ProcessorProperties(null,
                new ProcessorProperties.CardSystem(failureRate, failuresPerLoading)));
    }

    @Test
    void failsTheFirstAttemptsOfEachLoadingThenLoads() {
        SimulatedCardSystem cards = cardSystem(0.0, 2);
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();

        assertThatThrownBy(() -> cards.load("C1", "SINGLE_TRIP", first)).isInstanceOf(CardSystemUnavailableException.class);
        assertThatThrownBy(() -> cards.load("C2", "SINGLE_TRIP", second)).isInstanceOf(CardSystemUnavailableException.class);
        assertThatThrownBy(() -> cards.load("C1", "SINGLE_TRIP", first)).isInstanceOf(CardSystemUnavailableException.class);
        assertThatCode(() -> cards.load("C1", "SINGLE_TRIP", first)).doesNotThrowAnyException();
        assertThatThrownBy(() -> cards.load("C2", "SINGLE_TRIP", second)).isInstanceOf(CardSystemUnavailableException.class);
        assertThatCode(() -> cards.load("C2", "SINGLE_TRIP", second)).doesNotThrowAnyException();
    }

    @Test
    void withoutSimulatedFailuresAlwaysLoads() {
        SimulatedCardSystem cards = cardSystem(0.0, 0);
        UUID purchase = UUID.randomUUID();

        for (int i = 0; i < 100; i++) {
            assertThatCode(() -> cards.load("C1", "SINGLE_TRIP", purchase)).doesNotThrowAnyException();
        }
    }

    @Test
    void failureRateOfOneAlwaysFails() {
        SimulatedCardSystem cards = cardSystem(1.0, 0);

        assertThatThrownBy(() -> cards.load("C1", "SINGLE_TRIP", UUID.randomUUID()))
                .isInstanceOf(CardSystemUnavailableException.class);
    }
}
