package dev.transitflow.outbox;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.concurrent.CompletableFuture;

import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

/**
 * Publica no RabbitMQ com publisher confirms. O resultado só completa com sucesso depois do ack;
 * nack ou mensagem sem rota contam como falha. Como o envio não espera a confirmação, um lote inteiro
 * pode estar a caminho do broker ao mesmo tempo.
 */
@Component
class RabbitEventPublisher implements EventPublisher {

    private final RabbitTemplate rabbit;

    RabbitEventPublisher(RabbitTemplate rabbit) {
        this.rabbit = rabbit;
    }

    @Override
    public CompletableFuture<Void> send(OutboxEvent event) {
        MessageProperties props = new MessageProperties();
        props.setMessageId(event.eventId().toString());
        props.setType(event.eventType());
        props.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        props.setContentEncoding(StandardCharsets.UTF_8.name());
        props.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        props.setTimestamp(Date.from(event.createdAt()));
        props.setHeader("aggregate-id", event.aggregateId().toString());
        Message message = new Message(event.payload().getBytes(StandardCharsets.UTF_8), props);

        CorrelationData correlation = new CorrelationData(event.eventId().toString());
        try {
            rabbit.send(Messaging.EVENTS_EXCHANGE, event.eventType(), message, correlation);
        } catch (AmqpException e) {
            return CompletableFuture.failedFuture(
                    new EventPublishException("Broker indisponível: " + e.getMessage(), e));
        }
        // O Spring AMQP registra a devolução (sem rota) antes de completar a confirmação
        return correlation.getFuture().thenApply(confirm -> {
            if (correlation.getReturned() != null) {
                throw new EventPublishException(
                        "Evento sem rota no broker: " + correlation.getReturned().getReplyText());
            }
            if (!confirm.ack()) {
                throw new EventPublishException("Broker recusou o evento: " + confirm.reason());
            }
            return null;
        });
    }
}
