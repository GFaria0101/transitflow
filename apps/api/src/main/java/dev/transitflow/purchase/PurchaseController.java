package dev.transitflow.purchase;

import java.net.URI;
import java.util.List;
import java.util.UUID;

import dev.transitflow.card.CardAccess;
import dev.transitflow.security.CurrentUser;
import dev.transitflow.shared.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Validated
class PurchaseController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    static final String REPLAYED = "Idempotent-Replayed";

    private final PurchaseService service;
    private final PurchaseQueries queries;
    private final CardAccess cards;

    PurchaseController(PurchaseService service, PurchaseQueries queries, CardAccess cards) {
        this.service = service;
        this.queries = queries;
        this.cards = cards;
    }

    @PostMapping("/api/v1/purchases")
    ResponseEntity<PurchaseView> create(@RequestHeader(IDEMPOTENCY_KEY) @NotBlank @Size(max = 100) String key,
                                        @Valid @RequestBody CreatePurchaseRequest request,
                                        CurrentUser user) {
        PurchaseService.CreateResult result = service.create(user, key, request.cardId(), request.productCode());
        if (result.replayed()) {
            return ResponseEntity.ok().header(REPLAYED, "true").body(result.purchase());
        }
        return ResponseEntity.created(URI.create("/api/v1/purchases/" + result.purchase().id()))
                .body(result.purchase());
    }

    @GetMapping("/api/v1/purchases/{purchaseId}")
    PurchaseView get(@PathVariable UUID purchaseId, CurrentUser user) {
        return queries.findById(purchaseId)
                .filter(purchase -> user.canSee(purchase.ownerId()))
                .orElseThrow(() -> ApiException.notFound("Compra", purchaseId));
    }

    @GetMapping("/api/v1/cards/{cardId}/purchases")
    List<PurchaseView> history(@PathVariable UUID cardId, CurrentUser user) {
        cards.visibleCard(cardId, user);
        return queries.findByCard(cardId, 50);
    }

    record CreatePurchaseRequest(@NotNull UUID cardId, @NotBlank @Size(max = 40) String productCode) {
    }
}
