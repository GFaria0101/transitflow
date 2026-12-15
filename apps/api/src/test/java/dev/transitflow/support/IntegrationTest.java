package dev.transitflow.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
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
        "transitflow.loading.retry-poll-interval=100ms",
        "transitflow.loading.retry-base-delay=50ms",
        "transitflow.loading.max-attempts=3"
})
@Import({TestcontainersConfig.class, TestCardSystemConfig.class})
public abstract class IntegrationTest {

    protected static final ParameterizedTypeReference<Map<String, Object>> JSON = new ParameterizedTypeReference<>() {
    };

    @LocalServerPort
    int port;

    @Autowired
    protected JdbcClient jdbc;

    @Autowired
    protected ControllableCardSystem cardSystem;

    protected RestClient http;

    @BeforeEach
    void setUpClient() {
        cardSystem.reset();
        http = RestClient.builder()
                .baseUrl("http://localhost:" + port)
                .defaultStatusHandler(status -> true, (request, response) -> {
                })
                .build();
    }

    protected UUID newUser() {
        String externalId = "user-" + UUID.randomUUID();
        ResponseEntity<Map<String, Object>> response = http.post().uri("/api/v1/users")
                .body(Map.of("externalId", externalId, "displayName", "Teste"))
                .retrieve().toEntity(JSON);
        assertThat(response.getStatusCode().value()).isEqualTo(201);
        return UUID.fromString((String) response.getBody().get("id"));
    }

    protected UUID newCard() {
        UUID userId = newUser();
        ResponseEntity<Map<String, Object>> response = http.post().uri("/api/v1/users/{id}/cards", userId)
                .retrieve().toEntity(JSON);
        assertThat(response.getStatusCode().value()).isEqualTo(201);
        return UUID.fromString((String) response.getBody().get("id"));
    }

    protected ResponseEntity<Map<String, Object>> purchase(String key, UUID cardId, String productCode) {
        return http.post().uri("/api/v1/purchases")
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
        return http.post().uri("/api/v1/payment-provider/callbacks")
                .body(Map.of("eventId", eventId.toString(), "providerReference", reference, "result", result))
                .retrieve().toEntity(JSON);
    }

    protected String purchaseStatus(String purchaseId) {
        return jdbc.sql("select status from purchase where id = :id")
                .param("id", UUID.fromString(purchaseId)).query(String.class).single();
    }

    protected void awaitPurchaseStatus(String purchaseId, String expected) {
        await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofMillis(100))
                .untilAsserted(() -> assertThat(purchaseStatus(purchaseId)).isEqualTo(expected));
    }

    protected int count(String sql, String purchaseId) {
        return jdbc.sql(sql).param("id", UUID.fromString(purchaseId)).query(Integer.class).single();
    }
}
