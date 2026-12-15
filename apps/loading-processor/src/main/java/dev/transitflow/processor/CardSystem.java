package dev.transitflow.processor;

import java.util.UUID;

/** Sistema externo que grava o título no cartão. Nesta versão é simulado. */
public interface CardSystem {

    /**
     * @throws CardSystemUnavailableException em falhas temporárias, que podem ser tentadas de novo
     */
    void load(String cardNumber, String productCode, UUID purchaseId);
}
