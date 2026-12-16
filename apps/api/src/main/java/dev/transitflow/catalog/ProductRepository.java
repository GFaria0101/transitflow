package dev.transitflow.catalog;

import static dev.transitflow.shared.Jdbc.nullableInt;
import static dev.transitflow.shared.Jdbc.uuid;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ProductRepository {

    private static final String COLUMNS = "id, code, name, price, currency, validity_days, trips, active";

    private final JdbcClient jdbc;

    ProductRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<Product> findActive() {
        return jdbc.sql("select " + COLUMNS + " from product where active order by price desc")
                .query(ProductRepository::map)
                .list();
    }

    public Optional<Product> findByCode(String code) {
        return jdbc.sql("select " + COLUMNS + " from product where code = :code")
                .param("code", code)
                .query(ProductRepository::map)
                .optional();
    }

    public Optional<Product> findById(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from product where id = :id")
                .param("id", id)
                .query(ProductRepository::map)
                .optional();
    }

    void update(UUID id, BigDecimal price, boolean active) {
        jdbc.sql("update product set price = :price, active = :active where id = :id")
                .param("id", id)
                .param("price", price)
                .param("active", active)
                .update();
    }

    private static Product map(ResultSet rs, int row) throws SQLException {
        return new Product(uuid(rs, "id"), rs.getString("code"), rs.getString("name"),
                rs.getBigDecimal("price"), rs.getString("currency"),
                nullableInt(rs, "validity_days"), nullableInt(rs, "trips"), rs.getBoolean("active"));
    }
}
