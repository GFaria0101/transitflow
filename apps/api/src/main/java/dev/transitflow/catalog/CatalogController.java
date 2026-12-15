package dev.transitflow.catalog;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class CatalogController {

    private final ProductRepository products;

    CatalogController(ProductRepository products) {
        this.products = products;
    }

    @GetMapping("/api/v1/products")
    List<Product> list() {
        return products.findActive();
    }
}
