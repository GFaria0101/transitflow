package dev.transitflow.loading;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import dev.transitflow.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

class LoadingRetryIT extends IntegrationTest {

    @Test
    void temporaryFailuresAreRetriedUntilTheLoadingCompletes() {
        cardSystem.failNext(2);
        String[] purchase = newPurchase(newCard(), "MONTHLY_PASS");

        callback(UUID.randomUUID(), purchase[1], "CONFIRMED");

        awaitPurchaseStatus(purchase[0], "COMPLETED");
        assertThat(count("select attempts from loading where purchase_id = :id", purchase[0])).isEqualTo(3);
        assertThat(count("select count(*) from loaded_product where purchase_id = :id", purchase[0])).isEqualTo(1);
    }

    @Test
    void exhaustedRetriesGoToSupportAndReprocessingIsAudited() {
        cardSystem.failAlways(true);
        String[] purchase = newPurchase(newCard(), "SINGLE_TRIP");
        callback(UUID.randomUUID(), purchase[1], "CONFIRMED");

        awaitPurchaseStatus(purchase[0], "LOADING_FAILED");
        UUID loadingId = jdbc.sql("select id from loading where purchase_id = :id")
                .param("id", UUID.fromString(purchase[0])).query(UUID.class).single();
        assertThat(count("select attempts from loading where purchase_id = :id", purchase[0])).isEqualTo(3);

        List<Map<String, Object>> failed = http.get().uri("/api/v1/support/loadings?status=FAILED&limit=200")
                .retrieve().body(new org.springframework.core.ParameterizedTypeReference<>() {
                });
        assertThat(failed).extracting(l -> l.get("id")).contains(loadingId.toString());

        // Sem ator identificado o reprocessamento é recusado
        ResponseEntity<Map<String, Object>> anonymous = http.post()
                .uri("/api/v1/support/loadings/{id}/reprocess", loadingId)
                .body(Map.of("reason", "sistema de cartões normalizado"))
                .retrieve().toEntity(JSON);
        assertThat(anonymous.getStatusCode().value()).isEqualTo(400);

        cardSystem.reset();
        ResponseEntity<Map<String, Object>> reprocess = http.post()
                .uri("/api/v1/support/loadings/{id}/reprocess", loadingId)
                .header("X-Actor", "suporte.ana")
                .body(Map.of("reason", "sistema de cartões normalizado"))
                .retrieve().toEntity(JSON);
        assertThat(reprocess.getStatusCode().value()).isEqualTo(200);

        awaitPurchaseStatus(purchase[0], "COMPLETED");
        List<Map<String, Object>> audit = http.get().uri("/api/v1/support/audit?referenceId={id}", loadingId)
                .retrieve().body(new org.springframework.core.ParameterizedTypeReference<>() {
                });
        assertThat(audit).singleElement().satisfies(entry -> {
            assertThat(entry).containsEntry("actor", "suporte.ana")
                    .containsEntry("action", "LOADING_REPROCESS_REQUESTED")
                    .containsEntry("reason", "sistema de cartões normalizado");
        });
    }

    @Test
    void onlyFailedLoadingsCanBeReprocessed() {
        String[] purchase = newPurchase(newCard(), "SINGLE_TRIP");
        callback(UUID.randomUUID(), purchase[1], "CONFIRMED");
        awaitPurchaseStatus(purchase[0], "COMPLETED");
        UUID loadingId = jdbc.sql("select id from loading where purchase_id = :id")
                .param("id", UUID.fromString(purchase[0])).query(UUID.class).single();

        ResponseEntity<Map<String, Object>> response = http.post()
                .uri("/api/v1/support/loadings/{id}/reprocess", loadingId)
                .header("X-Actor", "suporte.ana")
                .body(Map.of("reason", "teste"))
                .retrieve().toEntity(JSON);

        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(response.getBody()).containsEntry("code", "LOADING_NOT_FAILED");
    }

    @Test
    void blockedCardFailsWithoutRetrying() {
        UUID card = newCard();
        String[] purchase = newPurchase(card, "MONTHLY_PASS");
        jdbc.sql("update card set status = 'BLOCKED' where id = :id").param("id", card).update();

        callback(UUID.randomUUID(), purchase[1], "CONFIRMED");

        awaitPurchaseStatus(purchase[0], "LOADING_FAILED");
        assertThat(count("select attempts from loading where purchase_id = :id", purchase[0])).isEqualTo(1);
        assertThat(jdbc.sql("select last_error from loading where purchase_id = :id")
                .param("id", UUID.fromString(purchase[0])).query(String.class).single()).startsWith("CARD_BLOCKED");
    }
}
