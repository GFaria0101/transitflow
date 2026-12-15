package dev.transitflow.support;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import dev.transitflow.loading.CardSystem;
import dev.transitflow.loading.CardSystemUnavailableException;

/** Sistema de cartões de teste: permite provocar falhas temporárias de forma determinística. */
public class ControllableCardSystem implements CardSystem {

    private final AtomicInteger failuresLeft = new AtomicInteger();
    private volatile boolean alwaysFail;

    public void failNext(int times) {
        failuresLeft.set(times);
    }

    public void failAlways(boolean value) {
        alwaysFail = value;
    }

    public void reset() {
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
