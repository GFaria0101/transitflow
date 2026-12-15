package dev.transitflow.card;

import java.net.URI;
import java.time.Clock;
import java.util.List;
import java.util.UUID;

import dev.transitflow.shared.ApiException;
import dev.transitflow.user.UserRepository;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class CardController {

    private final CardRepository cards;
    private final LoadedProductRepository loadedProducts;
    private final UserRepository users;
    private final Clock clock;

    CardController(CardRepository cards, LoadedProductRepository loadedProducts, UserRepository users, Clock clock) {
        this.cards = cards;
        this.loadedProducts = loadedProducts;
        this.users = users;
        this.clock = clock;
    }

    @PostMapping("/api/v1/users/{userId}/cards")
    ResponseEntity<Card> issue(@PathVariable UUID userId) {
        requireUser(userId);
        Card card = cards.issue(userId, clock.instant());
        return ResponseEntity.created(URI.create("/api/v1/cards/" + card.id())).body(card);
    }

    @GetMapping("/api/v1/users/{userId}/cards")
    List<Card> listByOwner(@PathVariable UUID userId) {
        requireUser(userId);
        return cards.findByOwner(userId);
    }

    @GetMapping("/api/v1/cards/{cardId}")
    CardDetails get(@PathVariable UUID cardId) {
        Card card = cards.findById(cardId).orElseThrow(() -> ApiException.notFound("Cartão", cardId));
        return new CardDetails(card, loadedProducts.findByCard(cardId));
    }

    private void requireUser(UUID userId) {
        if (!users.exists(userId)) {
            throw ApiException.notFound("Usuário", userId);
        }
    }

    record CardDetails(Card card, List<LoadedProduct> products) {
    }
}
