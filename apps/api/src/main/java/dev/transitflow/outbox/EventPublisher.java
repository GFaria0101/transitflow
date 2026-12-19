package dev.transitflow.outbox;

import java.util.concurrent.CompletableFuture;

/**
 * Envia um evento da outbox ao broker sem esperar a confirmação. O resultado completa quando o broker
 * confirma o recebimento, ou com {@link EventPublishException} se não houver certeza de que recebeu
 * (recusa, mensagem sem rota, broker indisponível). Quem chama decide quanto esperar.
 */
public interface EventPublisher {

    CompletableFuture<Void> send(OutboxEvent event);
}
