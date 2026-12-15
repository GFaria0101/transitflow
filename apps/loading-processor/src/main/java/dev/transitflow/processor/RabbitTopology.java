package dev.transitflow.processor;

import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.Declarables;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Mesma topologia declarada pela API (dev.transitflow.outbox.RabbitTopology). Os argumentos precisam
 * ser idênticos; caso contrário o RabbitMQ recusa a declaração com PRECONDITION_FAILED.
 */
@Configuration(proxyBeanMethods = false)
class RabbitTopology {

    static final String EVENTS_EXCHANGE = "transitflow.events";
    static final String DEAD_LETTER_EXCHANGE = "transitflow.events.dlx";
    static final String LOADING_QUEUE = "loading.requested";
    static final String LOADING_DLQ = "loading.requested.dlq";
    static final String LOADING_REQUESTED = "LoadingRequested";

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
                BindingBuilder.bind(loading).to(events).with(LOADING_REQUESTED),
                BindingBuilder.bind(loadingDlq).to(deadLetters).with(LOADING_DLQ));
    }
}
