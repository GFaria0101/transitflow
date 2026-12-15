package dev.transitflow.purchase;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.Test;

class RequestHashTest {

    @Test
    void sameRequestProducesSameHash() {
        UUID card = UUID.randomUUID();
        assertThat(PurchaseService.requestHash(card, "MONTHLY_PASS"))
                .isEqualTo(PurchaseService.requestHash(card, "MONTHLY_PASS"))
                .hasSize(64);
    }

    @Test
    void differentProductProducesDifferentHash() {
        UUID card = UUID.randomUUID();
        assertThat(PurchaseService.requestHash(card, "MONTHLY_PASS"))
                .isNotEqualTo(PurchaseService.requestHash(card, "SINGLE_TRIP"));
    }
}
