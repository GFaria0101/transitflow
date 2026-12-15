package dev.transitflow.loading;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import dev.transitflow.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.ResponseEntity;

class SupportReprocessIT extends IntegrationTest {

    private static final ParameterizedTypeReference<List<Map<String, Object>>> LIST = new ParameterizedTypeReference<>() {
    };

    @Test
    void failedLoadingIsListedAndReprocessingIsAudited() {
        String[] purchase = newPurchase(newCard(), "SINGLE_TRIP");
        callback(UUID.randomUUID(), purchase[1], "CONFIRMED");
        UUID loadingId = loadingId(purchase[0]);
        simulateExhaustedRetries(loadingId, purchase[0]);

        List<Map<String, Object>> failed = http.get().uri("/api/v1/support/loadings?status=FAILED&limit=200")
                .retrieve().body(LIST);
        assertThat(failed).extracting(l -> l.get("id")).contains(loadingId.toString());

        // Sem ator identificado o reprocessamento é recusado
        ResponseEntity<Map<String, Object>> anonymous = http.post()
                .uri("/api/v1/support/loadings/{id}/reprocess", loadingId)
                .body(Map.of("reason", "sistema de cartões normalizado"))
                .retrieve().toEntity(JSON);
        assertThat(anonymous.getStatusCode().value()).isEqualTo(400);

        ResponseEntity<Map<String, Object>> reprocess = http.post()
                .uri("/api/v1/support/loadings/{id}/reprocess", loadingId)
                .header("X-Actor", "suporte.ana")
                .body(Map.of("reason", "sistema de cartões normalizado"))
                .retrieve().toEntity(JSON);

        assertThat(reprocess.getStatusCode().value()).isEqualTo(200);
        assertThat(reprocess.getBody()).containsEntry("status", "RETRY_SCHEDULED").containsEntry("attempts", 0);
        assertThat(purchaseStatus(purchase[0])).isEqualTo("PAID");
        List<Map<String, Object>> audit = http.get().uri("/api/v1/support/audit?referenceId={id}", loadingId)
                .retrieve().body(LIST);
        assertThat(audit).singleElement().satisfies(entry -> assertThat(entry)
                .containsEntry("actor", "suporte.ana")
                .containsEntry("action", "LOADING_REPROCESS_REQUESTED")
                .containsEntry("reason", "sistema de cartões normalizado"));
    }

    @Test
    void onlyFailedLoadingsCanBeReprocessed() {
        String[] purchase = newPurchase(newCard(), "SINGLE_TRIP");
        callback(UUID.randomUUID(), purchase[1], "CONFIRMED");

        ResponseEntity<Map<String, Object>> response = http.post()
                .uri("/api/v1/support/loadings/{id}/reprocess", loadingId(purchase[0]))
                .header("X-Actor", "suporte.ana")
                .body(Map.of("reason", "teste"))
                .retrieve().toEntity(JSON);

        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(response.getBody()).containsEntry("code", "LOADING_NOT_FAILED");
    }

    /** Coloca o carregamento no estado que o processador deixaria depois de esgotar as tentativas. */
    private void simulateExhaustedRetries(UUID loadingId, String purchaseId) {
        jdbc.sql("""
                        update loading set status = 'FAILED', attempts = 5,
                                           last_error = 'RETRIES_EXHAUSTED: teste' where id = :id""")
                .param("id", loadingId).update();
        jdbc.sql("update purchase set status = 'LOADING_FAILED' where id = :id")
                .param("id", UUID.fromString(purchaseId)).update();
    }
}
