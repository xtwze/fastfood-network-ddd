package ru.fastfood.inventory;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.fastfood.Product;

@Service
class Stocktaking {
    record Count(long id, Product product, long version, boolean applied) {}

    record CountLine(long batchId, BigDecimal expected, BigDecimal actual) {
        public BigDecimal difference() {
            return actual.subtract(expected);
        }
    }

    record CountForm(long version, List<Inventory.Batch> batches) {}

    private static final String COUNTS = """
            select id, product_code, stock_version, applied_at is not null as applied
            from inventory_count
            """;
    private static final RowMapper<Count> COUNT = (rs, i) -> new Count(rs.getLong("id"),
            Product.valueOf(rs.getString("product_code")), rs.getLong("stock_version"), rs.getBoolean("applied"));

    private final Inventory inventory;
    private final JdbcTemplate db;

    Stocktaking(Inventory inventory, JdbcTemplate db) {
        this.inventory = inventory;
        this.db = db;
    }

    @Transactional
    public CountForm form(Product product) {
        long version = inventory.lock(product);
        return new CountForm(version, inventory.usableBatches(product, inventory.today()));
    }

    @Transactional
    public long record(Product product, long expectedVersion, Map<Long, BigDecimal> actual) {
        long version = inventory.lock(product);
        if (version != expectedVersion) {
            throw new StockRejected("Запас изменился. Откройте свежую форму и повторите подсчёт.");
        }
        List<Inventory.Batch> batches = inventory.usableBatches(product, inventory.today());
        if (batches.isEmpty() || batches.size() != actual.size()
                || batches.stream().anyMatch(batch -> !actual.containsKey(batch.id()))) {
            throw new StockRejected("Проверьте фактический остаток каждой пригодной партии.");
        }
        actual.values().forEach(Inventory::validateQuantity);

        long id = db.queryForObject("""
                insert into inventory_count(product_code, stock_version) values (?, ?) returning id
                """, Long.class, product.name(), version);
        for (Inventory.Batch batch : batches) {
            db.update("""
                    insert into inventory_count_line(count_id, batch_id, expected, actual)
                    values (?, ?, ?, ?)
                    """, id, batch.id(), batch.quantity(), actual.get(batch.id()));
        }
        return id;
    }

    Count get(long id) {
        return db.query(COUNTS + " where id = ?", COUNT, id).stream().findFirst()
                .orElseThrow(() -> new StockRejected("Подсчёт не найден."));
    }

    List<Count> recentCounts() {
        return db.query(COUNTS + " order by id desc limit 20", COUNT);
    }

    List<CountLine> lines(long id) {
        return db.query("select * from inventory_count_line where count_id = ? order by batch_id",
                (rs, i) -> new CountLine(rs.getLong("batch_id"), rs.getBigDecimal("expected"),
                        rs.getBigDecimal("actual")), id);
    }

    @Transactional
    public void apply(long id) {
        Product product = get(id).product();
        long currentVersion = inventory.lock(product);
        Count count = get(id);
        if (count.applied()) {
            throw new StockRejected("Этот подсчёт уже применён.");
        }
        LocalDate date = inventory.today();
        List<Inventory.Batch> batches = inventory.usableBatches(product, date);
        List<CountLine> lines = lines(id);
        Map<Long, Inventory.Batch> byId = new HashMap<>();
        batches.forEach(batch -> byId.put(batch.id(), batch));
        if (count.version() != currentVersion || byId.size() != lines.size()
                || lines.stream().anyMatch(line -> !byId.containsKey(line.batchId()))) {
            throw new StockRejected("Подсчёт устарел. Зафиксируйте фактический остаток заново.");
        }

        for (CountLine line : lines) {
            inventory.setQuantity(byId.get(line.batchId()), line.actual(), Inventory.MovementKind.ADJUSTMENT);
        }
        if (lines.stream().anyMatch(line -> line.difference().signum() != 0)) {
            inventory.stockChanged(product, date);
        }
        db.update("update inventory_count set applied_at = current_timestamp where id = ?", id);
    }
}
