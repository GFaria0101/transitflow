package dev.transitflow.processor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * O esquema pertence à API: os testes aplicam as migrações dela diretamente do repositório,
 * para que o processador seja testado contra o mesmo banco que roda em produção.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "spring.flyway.locations=filesystem:../api/src/main/resources/db/migration",
        "transitflow.loading.retry-poll-interval=100ms",
        "transitflow.loading.retry-base-delay=50ms",
        "transitflow.loading.max-attempts=3",
        "spring.rabbitmq.listener.simple.retry.initial-interval=50ms"
})
@Import(TestInfrastructure.class)
abstract class ProcessorIntegrationTest {

    @Autowired
    protected JdbcClient jdbc;

    @Autowired
    protected RabbitTemplate rabbit;

    @Autowired
    protected ControllableCardSystem cardSystem;

    @BeforeEach
    void resetCardSystem() {
        cardSystem.reset();
    }

    /** Cria usuário, cartão, compra paga e carregamento pendente, como a API deixaria. */
    protected Fixture paidPurchase(String productCode) {
        UUID user = UUID.randomUUID();
        UUID card = UUID.randomUUID();
        UUID purchase = UUID.randomUUID();
        UUID loading = UUID.randomUUID();
        jdbc.sql("insert into app_user values (:id, :ext, 'Teste', now())")
                .param("id", user).param("ext", "user-" + user).update();
        jdbc.sql("insert into card values (:id, 'TF' || nextval('card_number_seq'), :owner, 'ACTIVE', now())")
                .param("id", card).param("owner", user).update();
        jdbc.sql("""
                        insert into purchase (id, buyer_id, idempotency_key, request_hash, card_id, product_id, amount, currency,
                                              status, created_at, updated_at)
                        select :id, :buyer, :key, repeat('0', 64), :card, p.id, p.price, p.currency, 'PAID', now(), now()
                        from product p where p.code = :code""")
                .param("id", purchase).param("buyer", user).param("key", UUID.randomUUID().toString()).param("card", card)
                .param("code", productCode).update();
        jdbc.sql("""
                        insert into payment values (gen_random_uuid(), :purchase, :ref, 'CONFIRMED', now(), now())""")
                .param("purchase", purchase).param("ref", "PAY-" + purchase).update();
        jdbc.sql("insert into loading (id, purchase_id, status, created_at, updated_at) values (:id, :p, 'PENDING', now(), now())")
                .param("id", loading).param("p", purchase).update();
        return new Fixture(card, purchase, loading);
    }

    protected void publish(UUID eventId, Fixture fixture) {
        publishRaw(eventId == null ? null : eventId.toString(),
                "{\"loadingId\":\"%s\",\"purchaseId\":\"%s\"}".formatted(fixture.loading(), fixture.purchase()));
    }

    protected void publishRaw(String messageId, String body) {
        MessageProperties props = new MessageProperties();
        props.setMessageId(messageId);
        props.setType(RabbitTopology.LOADING_REQUESTED);
        props.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        rabbit.send(RabbitTopology.EVENTS_EXCHANGE, RabbitTopology.LOADING_REQUESTED,
                new Message(body.getBytes(StandardCharsets.UTF_8), props));
    }

    protected String loadingStatus(Fixture fixture) {
        return jdbc.sql("select status from loading where id = :id")
                .param("id", fixture.loading()).query(String.class).single();
    }

    protected int attempts(Fixture fixture) {
        return jdbc.sql("select attempts from loading where id = :id")
                .param("id", fixture.loading()).query(Integer.class).single();
    }

    protected String purchaseStatus(Fixture fixture) {
        return jdbc.sql("select status from purchase where id = :id")
                .param("id", fixture.purchase()).query(String.class).single();
    }

    protected int loadedProducts(Fixture fixture) {
        return jdbc.sql("select count(*) from loaded_product where purchase_id = :id")
                .param("id", fixture.purchase()).query(Integer.class).single();
    }

    protected void awaitLoadingStatus(Fixture fixture, String expected) {
        await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofMillis(100))
                .untilAsserted(() -> assertThat(loadingStatus(fixture)).isEqualTo(expected));
    }

    record Fixture(UUID card, UUID purchase, UUID loading) {
    }
}
