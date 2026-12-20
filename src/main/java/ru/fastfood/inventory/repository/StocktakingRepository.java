package ru.fastfood.inventory.repository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import ru.fastfood.Product;
import ru.fastfood.inventory.model.StockData.Count;
import ru.fastfood.inventory.model.StockData.CountLine;

@Repository
public class StocktakingRepository {
    private static final String COUNTS = """
            select id, product_code, stock_version, applied_at is not null as applied
            from inventory_count
            """;
    private static final RowMapper<Count> COUNT = (rs, i) -> new Count(rs.getLong("id"),
            Product.valueOf(rs.getString("product_code")), rs.getLong("stock_version"), rs.getBoolean("applied"));

    private final JdbcTemplate db;

    StocktakingRepository(JdbcTemplate db) {
        this.db = db;
    }

    public long create(Product product, long version) {
        return db.queryForObject("""
                insert into inventory_count(product_code, stock_version) values (?, ?) returning id
                """, Long.class, product.name(), version);
    }

    public void addLine(long id, long batchId, BigDecimal expected, BigDecimal actual) {
        db.update("""
                insert into inventory_count_line(count_id, batch_id, expected, actual)
                values (?, ?, ?, ?)
                """, id, batchId, expected, actual);
    }

    public Optional<Count> find(long id) {
        return db.query(COUNTS + " where id = ?", COUNT, id).stream().findFirst();
    }

    public List<Count> recentCounts() {
        return db.query(COUNTS + " order by id desc limit 20", COUNT);
    }

    public List<CountLine> lines(long id) {
        return db.query("select * from inventory_count_line where count_id = ? order by batch_id",
                (rs, i) -> new CountLine(rs.getLong("batch_id"), rs.getBigDecimal("expected"),
                        rs.getBigDecimal("actual")), id);
    }

    public void markApplied(long id) {
        db.update("update inventory_count set applied_at = current_timestamp where id = ?", id);
    }
}
