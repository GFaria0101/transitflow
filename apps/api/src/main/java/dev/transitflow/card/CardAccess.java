package dev.transitflow.card;

import java.util.UUID;

import dev.transitflow.security.CurrentUser;
import dev.transitflow.shared.ApiException;
import org.springframework.stereotype.Component;

/**
 * Regra de dono do recurso para cartões. Um cartão de outra pessoa responde como inexistente
 * ({@code 404}), para não revelar quais identificadores existem.
 */
@Component
public class CardAccess {

    private final CardRepository cards;

    CardAccess(CardRepository cards) {
        this.cards = cards;
    }

    public Card visibleCard(UUID cardId, CurrentUser user) {
        return cards.findById(cardId)
                .filter(card -> user.canSee(card.ownerId()))
                .orElseThrow(() -> ApiException.notFound("Cartão", cardId));
    }

    /** Para operações que só o titular faz (comprar), mesmo que o ator seja do suporte. */
    public Card ownedCard(UUID cardId, CurrentUser user) {
        return cards.findById(cardId)
                .filter(card -> card.ownerId().equals(user.id()))
                .orElseThrow(() -> ApiException.notFound("Cartão", cardId));
    }
}
