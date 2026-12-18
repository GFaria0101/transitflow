package dev.transitflow.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.UUID;

import dev.transitflow.support.IntegrationTest;
import dev.transitflow.support.TestTokens;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestClient;

class AuthorizationIT extends IntegrationTest {

    @Test
    void catalogIsPublicButPurchasesNeedAToken() {
        assertThat(anonymous().get().uri("/api/v1/products").retrieve().toBodilessEntity()
                .getStatusCode().value()).isEqualTo(200);
        assertThat(anonymous().get().uri("/api/v1/me").retrieve().toBodilessEntity()
                .getStatusCode().value()).isEqualTo(401);
        assertThat(purchase(anonymous(), UUID.randomUUID().toString(), UUID.randomUUID(), "SINGLE_TRIP")
                .getStatusCode().value()).isEqualTo(401);
    }

    @Test
    void invalidTokensAreRejected() {
        for (String token : new String[]{
                TestTokens.withAudience("outra-api"),
                TestTokens.withIssuer("http://outro-emissor/realms/transitflow"),
                TestTokens.expired(),
                TestTokens.signedByAnotherKey(),
                "nao-e-um-jwt"}) {
            assertThat(as(token).get().uri("/api/v1/me").retrieve().toBodilessEntity().getStatusCode().value())
                    .as("token %s", token.length() > 20 ? token.substring(0, 20) : token)
                    .isEqualTo(401);
        }
    }

    @Test
    void passengerCannotSeeAnotherPassengersCardOrPurchases() {
        UUID card = newCard();
        String[] purchase = newPurchase(card, "SINGLE_TRIP");
        RestClient intruder = passenger();

        // 404, e não 403: não revela que o cartão ou a compra existem
        assertThat(status(intruder.get().uri("/api/v1/cards/{id}", card))).isEqualTo(404);
        assertThat(status(intruder.get().uri("/api/v1/cards/{id}/purchases", card))).isEqualTo(404);
        assertThat(status(intruder.get().uri("/api/v1/purchases/{id}", purchase[0]))).isEqualTo(404);
        assertThat(purchase(intruder, UUID.randomUUID().toString(), card, "SINGLE_TRIP").getStatusCode().value())
                .isEqualTo(404);

        // O titular vê
        assertThat(status(http.get().uri("/api/v1/cards/{id}", card))).isEqualTo(200);
        assertThat(status(http.get().uri("/api/v1/purchases/{id}", purchase[0]))).isEqualTo(200);
    }

    @Test
    void supportCanSeeAnyCardButCannotBuyWithIt() {
        UUID card = newCard();
        String[] purchase = newPurchase(card, "SINGLE_TRIP");

        assertThat(status(support().get().uri("/api/v1/cards/{id}", card))).isEqualTo(200);
        assertThat(status(support().get().uri("/api/v1/purchases/{id}", purchase[0]))).isEqualTo(200);
        assertThat(purchase(support(), UUID.randomUUID().toString(), card, "SINGLE_TRIP").getStatusCode().value())
                .isEqualTo(403);
    }

    @Test
    void eachRoleOnlyReachesItsOwnEndpoints() {
        String[] purchase = newPurchase(newCard(), "SINGLE_TRIP");

        // Passageiro não confirma o próprio pagamento nem usa funções de suporte ou administração
        assertThat(http.post().uri("/api/v1/payment-provider/callbacks")
                .body(Map.of("eventId", UUID.randomUUID().toString(), "providerReference", purchase[1],
                        "result", "CONFIRMED"))
                .retrieve().toBodilessEntity().getStatusCode().value()).isEqualTo(403);
        assertThat(status(http.get().uri("/api/v1/support/loadings"))).isEqualTo(403);
        assertThat(http.patch().uri("/api/v1/admin/products/SINGLE_TRIP")
                .body(Map.of("price", "0.01", "reason", "tentativa"))
                .retrieve().toBodilessEntity().getStatusCode().value()).isEqualTo(403);

        // Provedor de pagamentos só envia callbacks
        assertThat(status(paymentProvider().get().uri("/api/v1/purchases/{id}", purchase[0]))).isEqualTo(403);
        assertThat(purchaseStatus(purchase[0])).isEqualTo("PENDING_PAYMENT");
    }

    @Test
    void idempotencyKeysBelongToEachBuyer() {
        String key = UUID.randomUUID().toString();
        RestClient other = passenger();

        ResponseEntity<Map<String, Object>> mine = purchase(key, newCard(), "SINGLE_TRIP");
        ResponseEntity<Map<String, Object>> theirs = purchase(other, key, newCard(other), "SINGLE_TRIP");

        assertThat(mine.getStatusCode().value()).isEqualTo(201);
        assertThat(theirs.getStatusCode().value()).isEqualTo(201);
        assertThat(theirs.getBody().get("id")).isNotEqualTo(mine.getBody().get("id"));
    }

    @Test
    void userIsCreatedOnFirstAccessFromTheToken() {
        String subject = UUID.randomUUID().toString();
        RestClient client = as(TestTokens.issue(subject, "maria", java.util.List.of("passenger")));

        Map<String, Object> first = client.get().uri("/api/v1/me").retrieve().body(JSON);
        Map<String, Object> second = client.get().uri("/api/v1/me").retrieve().body(JSON);

        assertThat(first).containsEntry("username", "maria");
        assertThat(second.get("id")).isEqualTo(first.get("id"));
        assertThat(jdbc.sql("select count(*) from app_user where external_id = :sub")
                .param("sub", subject).query(Integer.class).single()).isEqualTo(1);
    }

    @Test
    void metricsAreOpenForScrapingWithoutPersonalData() {
        newPurchase(newCard(), "SINGLE_TRIP");

        String metrics = anonymous().get().uri("/actuator/prometheus").retrieve().body(String.class);

        assertThat(metrics)
                .contains("transitflow_purchase_requests_total{")
                .contains("transitflow_outbox_pending")
                .doesNotContain("passageiro-");
    }

    private static int status(RestClient.RequestHeadersSpec<?> request) {
        return request.retrieve().toBodilessEntity().getStatusCode().value();
    }
}
