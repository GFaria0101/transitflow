package dev.transitflow.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import dev.transitflow.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;

class OutboxPublishIT extends IntegrationTest {

    @Test
    void confirmedPaymentIsPublishedToTheLoadingQueue() {
        String[] purchase = newPurchase(newCard(), "MONTHLY_PASS");
        callback(UUID.randomUUID(), purchase[1], "CONFIRMED");
        UUID loadingId = loadingId(purchase[0]);

        awaitOutboxPublished(purchase[0]);
        Message message = receiveLoadingMessage(loadingId);

        UUID eventId = jdbc.sql("select event_id from outbox_event where aggregate_id = :id")
                .param("id", loadingId).query(UUID.class).single();
        assertThat(message.getMessageProperties().getMessageId()).isEqualTo(eventId.toString());
        assertThat(message.getMessageProperties().getType()).isEqualTo("LoadingRequested");
        assertThat(message.getMessageProperties().getReceivedDeliveryMode()).isEqualTo(MessageDeliveryMode.PERSISTENT);
        assertThat(new String(message.getBody(), StandardCharsets.UTF_8))
                .contains("\"loadingId\": \"" + loadingId + "\"")
                .contains("\"purchaseId\": \"" + purchase[0] + "\"");
    }
}
