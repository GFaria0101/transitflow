package dev.transitflow.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import dev.transitflow.outbox.Messaging;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "transitflow.outbox.poll-interval=100ms",
        "transitflow.security.issuer=" + TestTokens.ISSUER
})
@Import({TestcontainersConfig.class, TestSecurityConfig.class})
public abstract class IntegrationTest {

    protected static final ParameterizedTypeReference<Map<String, Object>> JSON = new ParameterizedTypeReference<>() {
    };

    @LocalServerPort
    int port;

    @Autowired
    protected JdbcClient jdbc;

    @Autowired
    protected RabbitTemplate rabbit;

    /** Cliente autenticado como um passageiro novo, criado para cada teste. */
    protected RestClient http;

    @BeforeEach
    void setUpClient() {
        http = passenger();
    }

    protected RestClient anonymous() {
        return client(null);
    }

    protected RestClient passenger() {
        String id = UUID.randomUUID().toString();
        return as(TestTokens.issue(id, "passageiro-" + id.substring(0, 8), List.of("passenger")));
    }

    protected RestClient support() {
        return as(TestTokens.issue(UUID.randomUUID().toString(), "suporte.ana", List.of("support")));
    }

    protected RestClient admin() {
        return as(TestTokens.issue(UUID.randomUUID().toString(), "admin.davi", List.of("admin")));
    }

    protected RestClient paymentProvider() {
        return as(TestTokens.issue(UUID.randomUUID().toString(), "service-account-payment-simulator",
                List.of("payment-provider")));
    }

    protected RestClient as(String token) {
        return client(token);
    }

    private RestClient client(String token) {
        RestClient.Builder builder = RestClient.builder()
                .baseUrl("http://localhost:" + port)
                .defaultStatusHandler(status -> true, (request, response) -> {
                });
        if (token != null) {
            builder.defaultHeader("Authorization", "Bearer " + token);
        }
        return builder.build();
    }

    protected UUID newCard() {
        return newCard(http);
    }

    protected UUID newCard(RestClient owner) {
        ResponseEntity<Map<String, Object>> response = owner.post().uri("/api/v1/me/cards").retrieve().toEntity(JSON);
        assertThat(response.getStatusCode().value()).isEqualTo(201);
        return UUID.fromString((String) response.getBody().get("id"));
    }

    protected ResponseEntity<Map<String, Object>> purchase(String key, UUID cardId, String productCode) {
        return purchase(http, key, cardId, productCode);
    }

    protected ResponseEntity<Map<String, Object>> purchase(RestClient buyer, String key, UUID cardId,
                                                           String productCode) {
        return buyer.post().uri("/api/v1/purchases")
                .header("Idempotency-Key", key)
                .body(Map.of("cardId", cardId.toString(), "productCode", productCode))
                .retrieve().toEntity(JSON);
    }

    /** Cria uma compra e devolve {@code [purchaseId, providerReference]}. */
    protected String[] newPurchase(UUID cardId, String productCode) {
        ResponseEntity<Map<String, Object>> response = purchase(UUID.randomUUID().toString(), cardId, productCode);
        assertThat(response.getStatusCode().value()).isEqualTo(201);
        @SuppressWarnings("unchecked")
        Map<String, Object> payment = (Map<String, Object>) response.getBody().get("payment");
        return new String[]{(String) response.getBody().get("id"), (String) payment.get("providerReference")};
    }

    protected ResponseEntity<Map<String, Object>> callback(UUID eventId, String reference, String result) {
        return paymentProvider().post().uri("/api/v1/payment-provider/callbacks")
                .body(Map.of("eventId", eventId.toString(), "providerReference", reference, "result", result))
                .retrieve().toEntity(JSON);
    }

    protected String purchaseStatus(String purchaseId) {
        return jdbc.sql("select status from purchase where id = :id")
                .param("id", UUID.fromString(purchaseId)).query(String.class).single();
    }

    protected UUID loadingId(String purchaseId) {
        return jdbc.sql("select id from loading where purchase_id = :id")
                .param("id", UUID.fromString(purchaseId)).query(UUID.class).single();
    }

    protected int count(String sql, String purchaseId) {
        return jdbc.sql(sql).param("id", UUID.fromString(purchaseId)).query(Integer.class).single();
    }

    protected void awaitOutboxPublished(String purchaseId) {
        await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofMillis(100)).untilAsserted(() ->
                assertThat(count("""
                        select count(*) from outbox_event
                        where aggregate_id = (select id from loading where purchase_id = :id)
                          and published_at is not null""", purchaseId)).isEqualTo(1));
    }

    /**
     * Consome a fila do processador até achar a mensagem do carregamento. Nos testes da API não há
     * processador, então as mensagens de outros testes também são retiradas da fila.
     */
    protected Message receiveLoadingMessage(UUID loadingId) {
        long deadline = System.currentTimeMillis() + 15_000;
        while (System.currentTimeMillis() < deadline) {
            Message message = rabbit.receive(Messaging.LOADING_QUEUE, 1_000);
            if (message != null && loadingId.toString().equals(message.getMessageProperties().getHeader("aggregate-id"))) {
                return message;
            }
        }
        throw new AssertionError("Mensagem do carregamento " + loadingId + " não chegou à fila");
    }
}
