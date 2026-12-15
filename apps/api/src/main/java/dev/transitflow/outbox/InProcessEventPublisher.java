package dev.transitflow.outbox;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Entrega o evento ao handler dentro da própria aplicação, numa transação separada da do relay.
 * Ver ADR 0005.
 */
@Component
class InProcessEventPublisher implements EventPublisher {

    private final Map<String, EventHandler> handlers;
    private final TransactionTemplate newTransaction;

    InProcessEventPublisher(List<EventHandler> handlers, PlatformTransactionManager transactionManager) {
        this.handlers = handlers.stream().collect(Collectors.toMap(EventHandler::eventType, Function.identity()));
        this.newTransaction = new TransactionTemplate(transactionManager);
        this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Override
    public void publish(OutboxEvent event) {
        EventHandler handler = handlers.get(event.eventType());
        if (handler == null) {
            throw new IllegalStateException("Nenhum handler para o evento " + event.eventType());
        }
        newTransaction.executeWithoutResult(status -> handler.handle(event));
    }
}
