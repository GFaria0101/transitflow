package dev.transitflow.outbox;

/** Consumidor de um tipo de evento. Precisa tolerar entregas repetidas. */
public interface EventHandler {

    String eventType();

    void handle(OutboxEvent event);
}
