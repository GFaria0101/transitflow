package dev.transitflow.outbox;

/**
 * Nomes da topologia no RabbitMQ. Os mesmos valores são declarados pelo {@code loading-processor};
 * as declarações são idempotentes e cada lado garante que a topologia existe antes de usá-la.
 */
public final class Messaging {

    public static final String EVENTS_EXCHANGE = "transitflow.events";
    public static final String DEAD_LETTER_EXCHANGE = "transitflow.events.dlx";
    public static final String LOADING_QUEUE = "loading.requested";
    public static final String LOADING_DLQ = "loading.requested.dlq";

    private Messaging() {
    }
}
