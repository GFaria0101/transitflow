package dev.transitflow.payment;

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

class PaymentCallbackIT extends IntegrationTest {

    @Test
    void confirmedPaymentLoadsTheProductOnce() {
        UUID card = newCard();
        String[] purchase = newPurchase(card, "MONTHLY_PASS");
        UUID eventId = UUID.randomUUID();

        ResponseEntity<Map<String, Object>> first = callback(eventId, purchase[1], "CONFIRMED");
        assertThat(first.getBody()).containsEntry("outcome", "APPLIED");
        awaitPurchaseStatus(purchase[0], "COMPLETED");

        // Mesmo evento entregue de novo
        assertThat(callback(eventId, purchase[1], "CONFIRMED").getBody()).containsEntry("outcome", "DUPLICATE");
        // Outra confirmação, com outro id, para o mesmo pagamento
        assertThat(callback(UUID.randomUUID(), purchase[1], "CONFIRMED").getBody())
                .containsEntry("outcome", "IGNORED");

        assertThat(count("select count(*) from loading where purchase_id = :id", purchase[0])).isEqualTo(1);
        assertThat(count("select count(*) from loaded_product where purchase_id = :id", purchase[0])).isEqualTo(1);

        Map<String, Object> cardDetails = http.get().uri("/api/v1/cards/{id}", card).retrieve().body(JSON);
        assertThat((List<?>) cardDetails.get("products")).hasSize(1);
    }

    @Test
    void declinedPaymentDoesNotCreateLoading() {
        String[] purchase = newPurchase(newCard(), "SINGLE_TRIP");

        assertThat(callback(UUID.randomUUID(), purchase[1], "DECLINED").getBody())
                .containsEntry("outcome", "APPLIED");

        assertThat(purchaseStatus(purchase[0])).isEqualTo("PAYMENT_DECLINED");
        assertThat(count("select count(*) from loading where purchase_id = :id", purchase[0])).isZero();
    }

    @Test
    void declineArrivingAfterConfirmationIsIgnored() {
        String[] purchase = newPurchase(newCard(), "SINGLE_TRIP");
        callback(UUID.randomUUID(), purchase[1], "CONFIRMED");

        ResponseEntity<Map<String, Object>> late = callback(UUID.randomUUID(), purchase[1], "DECLINED");

        assertThat(late.getBody()).containsEntry("outcome", "IGNORED").containsEntry("paymentStatus", "CONFIRMED");
        awaitPurchaseStatus(purchase[0], "COMPLETED");
    }

    @Test
    void unknownReferenceIsRejectedAndTheEventCanBeRetried() {
        UUID eventId = UUID.randomUUID();

        ResponseEntity<Map<String, Object>> response = callback(eventId, "PAY-DOES-NOT-EXIST", "CONFIRMED");

        assertThat(response.getStatusCode().value()).isEqualTo(404);
        assertThat(jdbc.sql("select count(*) from processed_event where event_id = :id")
                .param("id", eventId).query(Integer.class).single()).isZero();
    }

    @Test
    void concurrentDuplicateCallbacksHaveASingleEffect() throws Exception {
        String[] purchase = newPurchase(newCard(), "MONTHLY_PASS");
        UUID eventId = UUID.randomUUID();
        int requests = 10;
        CountDownLatch start = new CountDownLatch(1);
        List<Future<ResponseEntity<Map<String, Object>>>> futures = new ArrayList<>();

        try (ExecutorService pool = Executors.newFixedThreadPool(requests)) {
            for (int i = 0; i < requests; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return callback(eventId, purchase[1], "CONFIRMED");
                }));
            }
            start.countDown();
            List<Object> outcomes = new ArrayList<>();
            for (Future<ResponseEntity<Map<String, Object>>> future : futures) {
                outcomes.add(future.get().getBody().get("outcome"));
            }
            assertThat(outcomes).filteredOn("APPLIED"::equals).hasSize(1);
            assertThat(outcomes).filteredOn("DUPLICATE"::equals).hasSize(requests - 1);
        }

        awaitPurchaseStatus(purchase[0], "COMPLETED");
        assertThat(count("select count(*) from loading where purchase_id = :id", purchase[0])).isEqualTo(1);
        assertThat(count("select count(*) from loaded_product where purchase_id = :id", purchase[0])).isEqualTo(1);
    }
}
