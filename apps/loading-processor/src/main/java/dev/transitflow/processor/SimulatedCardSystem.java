package dev.transitflow.processor;

import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.springframework.stereotype.Component;

/** Simula o sistema de cartões, com uma taxa configurável de falhas temporárias. */
@Component
class SimulatedCardSystem implements CardSystem {

    private final double failureRate;

    SimulatedCardSystem(ProcessorProperties properties) {
        this.failureRate = properties.cardSystem().failureRate();
    }

    @Override
    public void load(String cardNumber, String productCode, UUID purchaseId) {
        if (failureRate > 0 && ThreadLocalRandom.current().nextDouble() < failureRate) {
            throw new CardSystemUnavailableException("Sistema de cartões indisponível (falha simulada)");
        }
    }
}
