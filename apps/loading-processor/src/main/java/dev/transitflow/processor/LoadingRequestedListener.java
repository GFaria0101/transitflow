package dev.transitflow.processor;

import java.util.UUID;

import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Consome {@code LoadingRequested}. Uma exceção aqui é falha técnica: o container tenta de novo em
 * memória e, esgotadas as tentativas, rejeita a mensagem sem reenfileirar, o que a envia para a DLQ.
 */
@Component
class LoadingRequestedListener {

    private final LoadingRequestedHandler handler;
    private final JsonMapper json;

    LoadingRequestedListener(LoadingRequestedHandler handler, JsonMapper json) {
        this.handler = handler;
        this.json = json;
    }

    @RabbitListener(queues = RabbitTopology.LOADING_QUEUE)
    void onMessage(Message message) {
        String messageId = message.getMessageProperties().getMessageId();
        if (messageId == null) {
            throw new IllegalArgumentException("Mensagem sem messageId (eventId)");
        }
        LoadingRequested event = json.readValue(message.getBody(), LoadingRequested.class);
        if (event.loadingId() == null) {
            throw new IllegalArgumentException("Mensagem sem loadingId");
        }
        handler.handle(UUID.fromString(messageId), event.loadingId());
    }

    record LoadingRequested(UUID loadingId, UUID purchaseId) {
    }
}
