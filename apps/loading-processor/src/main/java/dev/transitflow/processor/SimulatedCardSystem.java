package dev.transitflow.processor;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

import org.springframework.stereotype.Component;

/**
 * Simula o sistema de cartões, com falhas temporárias configuráveis.
 *
 * <p>{@code failuresPerLoading} faz as N primeiras tentativas de cada carregamento falharem, sempre: é a
 * forma de exercitar as novas tentativas com resultado previsível (no CI, por exemplo). {@code failureRate}
 * sorteia falhas em qualquer tentativa, mais parecido com um sistema instável de verdade; com ele, um
 * carregamento pode esgotar as tentativas.
 */
@Component
class SimulatedCardSystem implements CardSystem {

    private final double failureRate;
    private final int failuresPerLoading;
    /** Falhas já simuladas por compra; a entrada sai quando o carregamento passa. Só vale neste processo. */
    private final Map<UUID, Integer> failures = new ConcurrentHashMap<>();

    SimulatedCardSystem(ProcessorProperties properties) {
        this.failureRate = properties.cardSystem().failureRate();
        this.failuresPerLoading = properties.cardSystem().failuresPerLoading();
    }

    @Override
    public void load(String cardNumber, String productCode, UUID purchaseId) {
        if (failuresPerLoading > 0) {
            int failed = failures.merge(purchaseId, 1, Integer::sum);
            if (failed <= failuresPerLoading) {
                throw unavailable();
            }
            failures.remove(purchaseId);
        }
        if (failureRate > 0 && ThreadLocalRandom.current().nextDouble() < failureRate) {
            throw unavailable();
        }
    }

    private static CardSystemUnavailableException unavailable() {
        return new CardSystemUnavailableException("Sistema de cartões indisponível (falha simulada)");
    }
}
