package dev.transitflow.outbox;

/** Publica um evento da outbox. Na fase 5 ganha uma implementação com RabbitMQ. */
public interface EventPublisher {

    void publish(OutboxEvent event);
}
