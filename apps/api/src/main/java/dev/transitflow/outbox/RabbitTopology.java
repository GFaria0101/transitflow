package dev.transitflow.outbox;

import static dev.transitflow.outbox.Messaging.DEAD_LETTER_EXCHANGE;
import static dev.transitflow.outbox.Messaging.EVENTS_EXCHANGE;
import static dev.transitflow.outbox.Messaging.LOADING_DLQ;
import static dev.transitflow.outbox.Messaging.LOADING_QUEUE;

import dev.transitflow.loading.LoadingService;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * A API declara também a fila do consumidor: assim um evento publicado antes de o processador
 * subir pela primeira vez não é descartado por falta de rota.
 */
@Configuration(proxyBeanMethods = false)
class RabbitTopology {

    @Bean
    Declarables transitflowTopology() {
        TopicExchange events = new TopicExchange(EVENTS_EXCHANGE, true, false);
        DirectExchange deadLetters = new DirectExchange(DEAD_LETTER_EXCHANGE, true, false);
        Queue loading = QueueBuilder.durable(LOADING_QUEUE)
                .quorum()
                .deadLetterExchange(DEAD_LETTER_EXCHANGE)
                .deadLetterRoutingKey(LOADING_DLQ)
                .build();
        Queue loadingDlq = QueueBuilder.durable(LOADING_DLQ).quorum().build();
        return new Declarables(events, deadLetters, loading, loadingDlq,
                BindingBuilder.bind(loading).to(events).with(LoadingService.LOADING_REQUESTED),
                BindingBuilder.bind(loadingDlq).to(deadLetters).with(LOADING_DLQ));
    }
}
