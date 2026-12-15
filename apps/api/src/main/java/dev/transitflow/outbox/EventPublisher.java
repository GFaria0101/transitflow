package dev.transitflow.outbox;

/** Publica um evento da outbox. Deve lançar exceção se não tiver certeza de que o broker recebeu. */
public interface EventPublisher {

    void publish(OutboxEvent event);
}
