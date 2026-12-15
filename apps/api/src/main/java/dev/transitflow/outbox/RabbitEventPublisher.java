package dev.transitflow.outbox;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Date;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import dev.transitflow.shared.TransitFlowProperties;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

/**
 * Publica no RabbitMQ e espera a confirmação do broker (publisher confirms). O evento só é marcado
 * como publicado depois do ack; nack, mensagem sem rota ou timeout contam como falha.
 */
@Component
class RabbitEventPublisher implements EventPublisher {

    private final RabbitTemplate rabbit;
    private final Duration confirmTimeout;

    RabbitEventPublisher(RabbitTemplate rabbit, TransitFlowProperties properties) {
        this.rabbit = rabbit;
        this.confirmTimeout = properties.outbox().confirmTimeout();
    }

    @Override
    public void publish(OutboxEvent event) {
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
            CorrelationData.Confirm confirm = correlation.getFuture()
                    .get(confirmTimeout.toMillis(), TimeUnit.MILLISECONDS);
            if (correlation.getReturned() != null) {
                throw new EventPublishException("Evento sem rota no broker: " + correlation.getReturned().getReplyText());
            }
            if (!confirm.ack()) {
                throw new EventPublishException("Broker recusou o evento: " + confirm.reason());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new EventPublishException("Publicação interrompida", e);
        } catch (ExecutionException | TimeoutException e) {
            throw new EventPublishException("Sem confirmação do broker em " + confirmTimeout, e);
        }
    }
}
