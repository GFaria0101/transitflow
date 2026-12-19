package dev.transitflow.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import dev.transitflow.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.TestPropertySource;

/**
 * Broker recusando publicações: o evento fica pendente, o relay espera cada vez mais entre as
 * tentativas e publica quando o broker volta.
 */
@TestPropertySource(properties = {
        "transitflow.outbox.poll-interval=50ms",
        "transitflow.outbox.retry-base-delay=200ms",
        "transitflow.outbox.retry-max-delay=400ms"
})
class OutboxBrokerOutageIT extends IntegrationTest {

    @Autowired
    FlakyPublisher publisher;

    @Test
    void pendingEventIsPublishedAfterRecoveryWithoutHammeringTheBroker() throws Exception {
        publisher.brokerDown = true;
        String[] purchase = newPurchase(newCard(), "MONTHLY_PASS");
        callback(UUID.randomUUID(), purchase[1], "CONFIRMED");

        Thread.sleep(2_000);

        // Sem espera crescente seriam ~40 tentativas em 2 s (uma a cada 50 ms)
        assertThat(publisher.attempts.get()).isBetween(2, 10);
        assertThat(count("""
                select count(*) from outbox_event
                where aggregate_id = (select id from loading where purchase_id = :id) and published_at is null
                """, purchase[0])).isEqualTo(1);

        publisher.brokerDown = false;

        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(count("""
                select count(*) from outbox_event
                where aggregate_id = (select id from loading where purchase_id = :id) and published_at is not null
                """, purchase[0])).isEqualTo(1));
        receiveLoadingMessage(loadingId(purchase[0]));
    }

    static class FlakyPublisher implements EventPublisher {

        private final EventPublisher delegate;
        final AtomicInteger attempts = new AtomicInteger();
        volatile boolean brokerDown;

        FlakyPublisher(EventPublisher delegate) {
            this.delegate = delegate;
        }

        @Override
        public CompletableFuture<Void> send(OutboxEvent event) {
            if (brokerDown) {
                attempts.incrementAndGet();
                return CompletableFuture.failedFuture(new EventPublishException("Broker indisponível (teste)"));
            }
            return delegate.send(event);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Config {

        @Bean
        @Primary
        FlakyPublisher flakyPublisher(RabbitEventPublisher rabbitEventPublisher) {
            return new FlakyPublisher(rabbitEventPublisher);
        }
    }
}
