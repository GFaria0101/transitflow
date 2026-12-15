package dev.transitflow.catalog;

import java.math.BigDecimal;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonFormat;

/** Preço serializado como string decimal ("40.00") para não passar por ponto flutuante no cliente. */
public record Product(UUID id, String code, String name,
                      @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal price, String currency,
                      Integer validityDays, Integer trips, boolean active) {
}
