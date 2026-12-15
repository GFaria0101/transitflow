package dev.transitflow.processor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;

class LoadingConsumerIT extends ProcessorIntegrationTest {

    @Test
    void loadsTheProductAndCompletesThePurchase() {
        Fixture fixture = paidPurchase("MONTHLY_PASS");

        publish(UUID.randomUUID(), fixture);

        awaitLoadingStatus(fixture, "COMPLETED");
        assertThat(purchaseStatus(fixture)).isEqualTo("COMPLETED");
        assertThat(loadedProducts(fixture)).isEqualTo(1);
        assertThat(jdbc.sql("""
                        select valid_until - valid_from = interval '30 days' from loaded_product
                        where purchase_id = :id""")
                .param("id", fixture.purchase()).query(Boolean.class).single()).isTrue();
    }

    @Test
    void redeliveredAndRepublishedEventsDoNotLoadTwice() {
        Fixture fixture = paidPurchase("SINGLE_TRIP");
        UUID eventId = UUID.randomUUID();
        publish(eventId, fixture);
        awaitLoadingStatus(fixture, "COMPLETED");

        // Mesmo eventId (reentrega do broker ou relay que caiu antes de marcar o evento)
        publish(eventId, fixture);
        // Outro eventId para o mesmo carregamento
        publish(UUID.randomUUID(), fixture);

        await().during(Duration.ofSeconds(1)).atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(loadedProducts(fixture)).isEqualTo(1));
        assertThat(attempts(fixture)).isEqualTo(1);
    }

    @Test
    void temporaryFailuresAreRetriedUntilTheLoadingCompletes() {
        cardSystem.failNext(2);
        Fixture fixture = paidPurchase("MONTHLY_PASS");

        publish(UUID.randomUUID(), fixture);

        awaitLoadingStatus(fixture, "COMPLETED");
        assertThat(attempts(fixture)).isEqualTo(3);
        assertThat(loadedProducts(fixture)).isEqualTo(1);
    }

    @Test
    void exhaustedRetriesLeaveTheLoadingFailedForSupport() {
        cardSystem.failAlways(true);
        Fixture fixture = paidPurchase("SINGLE_TRIP");

        publish(UUID.randomUUID(), fixture);

        awaitLoadingStatus(fixture, "FAILED");
        assertThat(attempts(fixture)).isEqualTo(3);
        assertThat(purchaseStatus(fixture)).isEqualTo("LOADING_FAILED");
        assertThat(loadedProducts(fixture)).isZero();
    }

    @Test
    void loadingRescheduledBySupportIsPickedUp() {
        Fixture fixture = paidPurchase("SINGLE_TRIP");
        // Estado deixado pela API depois do reprocessamento
        jdbc.sql("update loading set status = 'RETRY_SCHEDULED', attempts = 0, next_attempt_at = now() where id = :id")
                .param("id", fixture.loading()).update();

        awaitLoadingStatus(fixture, "COMPLETED");
        assertThat(purchaseStatus(fixture)).isEqualTo("COMPLETED");
    }

    @Test
    void blockedCardFailsWithoutRetrying() {
        Fixture fixture = paidPurchase("MONTHLY_PASS");
        jdbc.sql("update card set status = 'BLOCKED' where id = :id").param("id", fixture.card()).update();

        publish(UUID.randomUUID(), fixture);

        awaitLoadingStatus(fixture, "FAILED");
        assertThat(attempts(fixture)).isEqualTo(1);
        assertThat(jdbc.sql("select last_error from loading where id = :id")
                .param("id", fixture.loading()).query(String.class).single()).startsWith("CARD_BLOCKED");
    }

    @Test
    void invalidMessageGoesToTheDeadLetterQueue() {
        String marker = UUID.randomUUID().toString();

        publishRaw(marker, "isto não é json");

        Message dead = awaitDeadLetter(marker);
        assertThat(new String(dead.getBody(), StandardCharsets.UTF_8)).isEqualTo("isto não é json");
        assertThat(jdbc.sql("select count(*) from processed_event where event_id = :id")
                .param("id", UUID.fromString(marker)).query(Integer.class).single()).isZero();
    }

    @Test
    void messageForUnknownLoadingGoesToTheDeadLetterQueue() {
        UUID eventId = UUID.randomUUID();

        publishRaw(eventId.toString(),
                "{\"loadingId\":\"%s\",\"purchaseId\":\"%s\"}".formatted(UUID.randomUUID(), UUID.randomUUID()));

        assertThat(awaitDeadLetter(eventId.toString())).isNotNull();
        // A transação foi desfeita: o evento pode ser reenviado da DLQ depois de corrigido
        assertThat(jdbc.sql("select count(*) from processed_event where event_id = :id")
                .param("id", eventId).query(Integer.class).single()).isZero();
    }

    private Message awaitDeadLetter(String messageId) {
        long deadline = System.currentTimeMillis() + 15_000;
        while (System.currentTimeMillis() < deadline) {
            Message message = rabbit.receive(RabbitTopology.LOADING_DLQ, 1_000);
            if (message != null && messageId.equals(message.getMessageProperties().getMessageId())) {
                return message;
            }
        }
        throw new AssertionError("Mensagem " + messageId + " não chegou à DLQ");
    }
}
