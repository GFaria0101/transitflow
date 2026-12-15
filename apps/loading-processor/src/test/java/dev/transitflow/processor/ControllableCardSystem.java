package dev.transitflow.processor;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/** Sistema de cartões de teste: permite provocar falhas temporárias de forma determinística. */
class ControllableCardSystem implements CardSystem {

    private final AtomicInteger failuresLeft = new AtomicInteger();
    private volatile boolean alwaysFail;

    void failNext(int times) {
        failuresLeft.set(times);
    }

    void failAlways(boolean value) {
        alwaysFail = value;
    }

    void reset() {
        failuresLeft.set(0);
        alwaysFail = false;
    }

    @Override
    public void load(String cardNumber, String productCode, UUID purchaseId) {
        if (alwaysFail || failuresLeft.getAndUpdate(n -> n > 0 ? n - 1 : 0) > 0) {
            throw new CardSystemUnavailableException("Sistema de cartões indisponível (teste)");
        }
    }
}
