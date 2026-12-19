package dev.transitflow.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import dev.transitflow.support.IntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/**
 * Acúmulo maior que um lote é esvaziado num único ciclo do relay, sem esperar o intervalo entre
 * ciclos (o gargalo medido no experimento 004 a 100 compras/s).
 */
@TestPropertySource(properties = {
        "transitflow.workers.enabled=false",
        "transitflow.outbox.batch-size=10"
})
class OutboxDrainIT extends IntegrationTest {

    @Autowired
    OutboxRelay relay;

    @AfterEach
    void purgeQueue() {
        new RabbitAdmin(rabbit.getConnectionFactory()).purgeQueue(Messaging.LOADING_QUEUE, false);
    }

    @Test
    void backlogLargerThanOneBatchIsPublishedInOneCycle() {
        UUID card = newCard();
        List<UUID> loadings = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            String[] purchase = newPurchase(card, "SINGLE_TRIP");
            callback(UUID.randomUUID(), purchase[1], "CONFIRMED");
            loadings.add(loadingId(purchase[0]));
        }

        relay.poll();

        Integer pending = jdbc.sql("""
                        select count(*) from outbox_event
                        where aggregate_id in (:ids) and published_at is null
                        """)
                .param("ids", loadings).query(Integer.class).single();
        assertThat(pending).isZero();
    }
}
