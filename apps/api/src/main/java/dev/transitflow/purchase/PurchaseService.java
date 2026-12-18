package dev.transitflow.purchase;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

import dev.transitflow.card.Card;
import dev.transitflow.card.CardAccess;
import dev.transitflow.card.CardStatus;
import dev.transitflow.catalog.Product;
import dev.transitflow.catalog.ProductRepository;
import dev.transitflow.payment.PaymentRepository;
import dev.transitflow.security.CurrentUser;
import dev.transitflow.shared.ApiException;
import dev.transitflow.shared.Tracing;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class PurchaseService {

    private static final Logger log = LoggerFactory.getLogger(PurchaseService.class);

    private final PurchaseRepository purchases;
    private final PurchaseQueries queries;
    private final CardAccess cards;
    private final ProductRepository products;
    private final PaymentRepository payments;
    private final Clock clock;
    private final MeterRegistry meters;

    PurchaseService(PurchaseRepository purchases, PurchaseQueries queries, CardAccess cards,
                    ProductRepository products, PaymentRepository payments, Clock clock, MeterRegistry meters) {
        this.meters = meters;
        this.purchases = purchases;
        this.queries = queries;
        this.cards = cards;
        this.products = products;
        this.payments = payments;
        this.clock = clock;
    }

    @Transactional
    public CreateResult create(CurrentUser buyer, String idempotencyKey, UUID cardId, String productCode) {
        String requestHash = requestHash(cardId, productCode);

        Optional<Purchase> existing = purchases.findByIdempotencyKey(buyer.id(), idempotencyKey);
        if (existing.isPresent()) {
            return replay(existing.get(), requestHash, productCode);
        }

        Card card = cards.ownedCard(cardId, buyer);
        if (card.status() != CardStatus.ACTIVE) {
            throw ApiException.unprocessable("CARD_NOT_ACTIVE", "O cartão " + card.number() + " não está ativo");
        }
        Product product = products.findByCode(productCode)
                .filter(Product::active)
                .orElseThrow(() -> ApiException.notFound("Produto", productCode));

        Instant now = clock.instant();
        Optional<UUID> inserted = purchases.insertIfAbsent(buyer.id(), idempotencyKey, requestHash, cardId, product.id(),
                product.price(), product.currency(), now);

        if (inserted.isEmpty()) {
            // Outra requisição com a mesma chave foi confirmada entre a leitura e a inserção.
            Purchase winner = purchases.findByIdempotencyKey(buyer.id(), idempotencyKey).orElseThrow();
            return replay(winner, requestHash, productCode);
        }

        payments.createPending(inserted.get(), now);
        count(productCode, "created");
        Tracing.tag(Tracing.PURCHASE_ID, inserted.get());
        log.atInfo().addKeyValue("purchase_id", inserted.get()).addKeyValue("product", productCode)
                .log("Compra criada purchaseId={} produto={}", inserted.get(), productCode);
        return new CreateResult(queries.findById(inserted.get()).orElseThrow(), false);
    }

    private CreateResult replay(Purchase purchase, String requestHash, String productCode) {
        if (!purchase.requestHash().equals(requestHash)) {
            throw ApiException.unprocessable("IDEMPOTENCY_KEY_REUSED",
                    "A chave de idempotência já foi usada com outro pedido");
        }
        count(productCode, "replayed");
        Tracing.tag(Tracing.PURCHASE_ID, purchase.id());
        return new CreateResult(queries.findById(purchase.id()).orElseThrow(), true);
    }

    /** Pedidos de compra por resultado: a proporção de "replayed" mostra quanto a idempotência evitou. */
    private void count(String productCode, String result) {
        meters.counter("transitflow.purchase.requests", "product", productCode, "result", result).increment();
    }

    static String requestHash(UUID cardId, String productCode) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest((cardId + "|" + productCode).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    record CreateResult(PurchaseView purchase, boolean replayed) {
    }
}
