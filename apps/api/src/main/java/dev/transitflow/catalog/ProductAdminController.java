package dev.transitflow.catalog;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;

import dev.transitflow.audit.AuditRepository;
import dev.transitflow.security.CurrentUser;
import dev.transitflow.shared.ApiException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Manutenção do catálogo (perfil {@code admin}). Mudanças de preço valem só para compras novas:
 * o valor de cada compra é copiado do produto no momento da compra.
 */
@RestController
class ProductAdminController {

    private final ProductRepository products;
    private final AuditRepository audit;
    private final Clock clock;

    ProductAdminController(ProductRepository products, AuditRepository audit, Clock clock) {
        this.products = products;
        this.audit = audit;
        this.clock = clock;
    }

    @PatchMapping("/api/v1/admin/products/{code}")
    @Transactional
    public Product update(@PathVariable String code, @Valid @RequestBody UpdateProductRequest request,
                          CurrentUser user) {
        Product current = products.findByCode(code).orElseThrow(() -> ApiException.notFound("Produto", code));
        if (request.price() == null && request.active() == null) {
            throw ApiException.unprocessable("NOTHING_TO_UPDATE", "Informe price e/ou active");
        }
        BigDecimal price = request.price() == null ? current.price() : request.price();
        boolean active = request.active() == null ? current.active() : request.active();
        Instant now = clock.instant();
        products.update(current.id(), price, active);
        audit.record(user.username(), "PRODUCT_UPDATED", "PRODUCT", current.id(),
                "%s (preço %s -> %s, ativo %s -> %s)".formatted(request.reason(), current.price(), price,
                        current.active(), active), now);
        return products.findById(current.id()).orElseThrow();
    }

    record UpdateProductRequest(@DecimalMin("0.00") @Digits(integer = 8, fraction = 2) BigDecimal price,
                                Boolean active,
                                @NotBlank @Size(max = 300) String reason) {
    }
}
