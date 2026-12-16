package dev.transitflow.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import dev.transitflow.support.IntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

class ProductAdminIT extends IntegrationTest {

    @AfterEach
    void restorePrice() {
        jdbc.sql("update product set price = 1.80, active = true where code = 'SINGLE_TRIP'").update();
    }

    @Test
    void adminChangesThePriceOnlyForNewPurchasesAndTheChangeIsAudited() {
        UUID card = newCard();
        String[] before = newPurchase(card, "SINGLE_TRIP");

        ResponseEntity<Map<String, Object>> response = admin().patch().uri("/api/v1/admin/products/SINGLE_TRIP")
                .body(Map.of("price", "1.95", "reason", "reajuste anual de preço — revisão nº 1"))
                .retrieve().toEntity(JSON);

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).containsEntry("price", "1.95");
        String[] after = newPurchase(card, "SINGLE_TRIP");
        assertThat(amount(before[0])).isEqualTo("1.80");
        assertThat(amount(after[0])).isEqualTo("1.95");

        UUID productId = UUID.fromString((String) response.getBody().get("id"));
        List<Map<String, Object>> audit = jdbc.sql("""
                        select actor, action, reason from audit_entry where reference_id = :id order by id desc limit 1""")
                .param("id", productId).query().listOfRows();
        assertThat(audit).singleElement().satisfies(entry -> {
            assertThat(entry).containsEntry("actor", "admin.davi").containsEntry("action", "PRODUCT_UPDATED");
            assertThat((String) entry.get("reason")).contains("reajuste anual de preço — revisão nº 1", "1.80 -> 1.95");
        });
    }

    @Test
    void inactiveProductCannotBeBought() {
        admin().patch().uri("/api/v1/admin/products/SINGLE_TRIP")
                .body(Map.of("active", false, "reason", "suspenso para teste")).retrieve().toBodilessEntity();

        assertThat(purchase(UUID.randomUUID().toString(), newCard(), "SINGLE_TRIP").getStatusCode().value())
                .isEqualTo(404);
    }

    @Test
    void invalidPriceIsRejected() {
        ResponseEntity<Map<String, Object>> response = admin().patch().uri("/api/v1/admin/products/SINGLE_TRIP")
                .body(Map.of("price", "1.999", "reason", "três casas decimais"))
                .retrieve().toEntity(JSON);

        assertThat(response.getStatusCode().value()).isEqualTo(400);
    }

    private String amount(String purchaseId) {
        return jdbc.sql("select amount::text from purchase where id = :id")
                .param("id", UUID.fromString(purchaseId)).query(String.class).single();
    }
}
