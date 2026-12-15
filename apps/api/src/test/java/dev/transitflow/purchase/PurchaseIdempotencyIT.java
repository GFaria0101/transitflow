package dev.transitflow.purchase;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import dev.transitflow.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

class PurchaseIdempotencyIT extends IntegrationTest {

    @Test
    void createsPurchaseWithProductPriceAndPendingPayment() {
        UUID card = newCard();

        ResponseEntity<Map<String, Object>> response = purchase(UUID.randomUUID().toString(), card, "MONTHLY_PASS");

        assertThat(response.getStatusCode().value()).isEqualTo(201);
        assertThat(response.getHeaders().getLocation()).isNotNull();
        assertThat(response.getBody()).containsEntry("status", "PENDING_PAYMENT")
                .containsEntry("amount", "40.00").containsEntry("currency", "EUR");
        String id = (String) response.getBody().get("id");
        assertThat(jdbc.sql("select amount::text from purchase where id = :id")
                .param("id", UUID.fromString(id)).query(String.class).single()).isEqualTo("40.00");
    }

    @Test
    void repeatingTheSameRequestReturnsTheSamePurchase() {
        UUID card = newCard();
        String key = UUID.randomUUID().toString();

        ResponseEntity<Map<String, Object>> first = purchase(key, card, "SINGLE_TRIP");
        ResponseEntity<Map<String, Object>> second = purchase(key, card, "SINGLE_TRIP");

        assertThat(first.getStatusCode().value()).isEqualTo(201);
        assertThat(second.getStatusCode().value()).isEqualTo(200);
        assertThat(second.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(second.getBody().get("id")).isEqualTo(first.getBody().get("id"));
        assertThat(purchasesWithKey(key)).isEqualTo(1);
    }

    @Test
    void reusingAKeyWithADifferentRequestIsRejected() {
        UUID card = newCard();
        String key = UUID.randomUUID().toString();
        purchase(key, card, "SINGLE_TRIP");

        ResponseEntity<Map<String, Object>> response = purchase(key, card, "MONTHLY_PASS");

        assertThat(response.getStatusCode().value()).isEqualTo(422);
        assertThat(response.getBody()).containsEntry("code", "IDEMPOTENCY_KEY_REUSED");
        assertThat(purchasesWithKey(key)).isEqualTo(1);
    }

    @Test
    void concurrentRequestsWithTheSameKeyCreateOnePurchase() throws Exception {
        UUID card = newCard();
        String key = UUID.randomUUID().toString();
        int requests = 20;
        CountDownLatch start = new CountDownLatch(1);
        List<Future<ResponseEntity<Map<String, Object>>>> futures = new ArrayList<>();

        try (ExecutorService pool = Executors.newFixedThreadPool(requests)) {
            for (int i = 0; i < requests; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return purchase(key, card, "MONTHLY_PASS");
                }));
            }
            start.countDown();

            List<Integer> statuses = new ArrayList<>();
            List<Object> ids = new ArrayList<>();
            for (Future<ResponseEntity<Map<String, Object>>> future : futures) {
                ResponseEntity<Map<String, Object>> response = future.get();
                statuses.add(response.getStatusCode().value());
                ids.add(response.getBody().get("id"));
            }

            assertThat(statuses).containsOnly(200, 201);
            assertThat(statuses).filteredOn(s -> s == 201).hasSize(1);
            assertThat(ids).containsOnly(ids.getFirst());
        }
        assertThat(purchasesWithKey(key)).isEqualTo(1);
        assertThat(jdbc.sql("""
                        select count(*) from payment pay join purchase p on p.id = pay.purchase_id
                        where p.idempotency_key = :key""")
                .param("key", key).query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void idempotencyKeyIsRequired() {
        UUID card = newCard();

        ResponseEntity<Map<String, Object>> response = http.post().uri("/api/v1/purchases")
                .body(Map.of("cardId", card.toString(), "productCode", "SINGLE_TRIP"))
                .retrieve().toEntity(JSON);

        assertThat(response.getStatusCode().value()).isEqualTo(400);
    }

    @Test
    void blockedCardCannotBuy() {
        UUID card = newCard();
        jdbc.sql("update card set status = 'BLOCKED' where id = :id").param("id", card).update();

        ResponseEntity<Map<String, Object>> response = purchase(UUID.randomUUID().toString(), card, "SINGLE_TRIP");

        assertThat(response.getStatusCode().value()).isEqualTo(422);
        assertThat(response.getBody()).containsEntry("code", "CARD_NOT_ACTIVE");
    }

    @Test
    void unknownProductIsNotFound() {
        ResponseEntity<Map<String, Object>> response = purchase(UUID.randomUUID().toString(), newCard(), "ANNUAL");

        assertThat(response.getStatusCode().value()).isEqualTo(404);
    }

    private int purchasesWithKey(String key) {
        return jdbc.sql("select count(*) from purchase where idempotency_key = :key")
                .param("key", key).query(Integer.class).single();
    }
}
