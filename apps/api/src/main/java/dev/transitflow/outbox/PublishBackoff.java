package dev.transitflow.outbox;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Espera crescente entre ciclos do relay depois de falhas consecutivas de publicação
 * (base × 2^(falhas-1), limitada a um teto). Um sucesso zera o contador.
 *
 * <p>O estado fica em memória, por instância da API: se o broker estiver fora, cada instância
 * desacelera sozinha, sem coordenação.
 */
class PublishBackoff {

    private final Clock clock;
    private final Duration baseDelay;
    private final Duration maxDelay;

    private int consecutiveFailures;
    private Instant nextAttemptAt = Instant.MIN;

    PublishBackoff(Clock clock, Duration baseDelay, Duration maxDelay) {
        this.clock = clock;
        this.baseDelay = baseDelay;
        this.maxDelay = maxDelay;
    }

    synchronized boolean shouldAttempt() {
        return !clock.instant().isBefore(nextAttemptAt);
    }

    /** @return a espera aplicada até a próxima tentativa */
    synchronized Duration recordFailure() {
        consecutiveFailures++;
        long factor = 1L << Math.min(consecutiveFailures - 1, 20);
        Duration delay = baseDelay.multipliedBy(factor);
        if (delay.compareTo(maxDelay) > 0) {
            delay = maxDelay;
        }
        nextAttemptAt = clock.instant().plus(delay);
        return delay;
    }

    /** @return quantas falhas consecutivas havia antes deste sucesso */
    synchronized int recordSuccess() {
        int previous = consecutiveFailures;
        consecutiveFailures = 0;
        nextAttemptAt = Instant.MIN;
        return previous;
    }

    synchronized int consecutiveFailures() {
        return consecutiveFailures;
    }
}
