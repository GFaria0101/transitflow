package dev.transitflow.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import dev.transitflow.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Simula a queda do relay entre publicar o evento e marcá-lo como publicado: o evento volta a ser
 * entregue e o consumidor não pode produzir um segundo efeito.
 */
class OutboxRedeliveryIT extends IntegrationTest {

    @Autowired
    OutboxRelay relay;

    @Test
    void redeliveredEventDoesNotLoadTwice() {
        String[] purchase = newPurchase(newCard(), "SINGLE_TRIP");
        callback(UUID.randomUUID(), purchase[1], "CONFIRMED");
        awaitPurchaseStatus(purchase[0], "COMPLETED");

        int reset = jdbc.sql("""
                        update outbox_event set published_at = null
                        where aggregate_id = (select id from loading where purchase_id = :id)
                        """)
                .param("id", UUID.fromString(purchase[0])).update();
        assertThat(reset).isEqualTo(1);

        relay.relayBatch();

        assertThat(count("""
                select count(*) from outbox_event
                where aggregate_id = (select id from loading where purchase_id = :id) and published_at is not null
                """, purchase[0])).isEqualTo(1);
        assertThat(count("select count(*) from loaded_product where purchase_id = :id", purchase[0])).isEqualTo(1);
        assertThat(count("select attempts from loading where purchase_id = :id", purchase[0])).isEqualTo(1);
    }
}
