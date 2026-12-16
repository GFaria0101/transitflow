package dev.transitflow.card;

import java.net.URI;
import java.time.Clock;
import java.util.List;
import java.util.UUID;

import dev.transitflow.security.CurrentUser;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class CardController {

    private final CardRepository cards;
    private final CardAccess access;
    private final LoadedProductRepository loadedProducts;
    private final Clock clock;

    CardController(CardRepository cards, CardAccess access, LoadedProductRepository loadedProducts, Clock clock) {
        this.cards = cards;
        this.access = access;
        this.loadedProducts = loadedProducts;
        this.clock = clock;
    }

    @PostMapping("/api/v1/me/cards")
    ResponseEntity<Card> issue(CurrentUser user) {
        Card card = cards.issue(user.id(), clock.instant());
        return ResponseEntity.created(URI.create("/api/v1/cards/" + card.id())).body(card);
    }

    @GetMapping("/api/v1/me/cards")
    List<Card> mine(CurrentUser user) {
        return cards.findByOwner(user.id());
    }

    @GetMapping("/api/v1/cards/{cardId}")
    CardDetails get(@PathVariable UUID cardId, CurrentUser user) {
        Card card = access.visibleCard(cardId, user);
        return new CardDetails(card, loadedProducts.findByCard(card.id()));
    }

    record CardDetails(Card card, List<LoadedProduct> products) {
    }
}
