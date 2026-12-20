package ru.fastfood.inventory.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import ru.fastfood.Product;
import ru.fastfood.inventory.model.StockData.Batch;
import ru.fastfood.inventory.model.StockData.Balance;
import ru.fastfood.inventory.model.StockData.Movement;
import ru.fastfood.inventory.model.StockData.MovementKind;
import ru.fastfood.inventory.api.StockReceiving.ReceiptLine;

@Repository
public class InventoryRepository {
    private static final RowMapper<Batch> BATCH = (rs, i) -> new Batch(rs.getLong("id"),
            Product.valueOf(rs.getString("product_code")), rs.getBigDecimal("quantity"),
            rs.getObject("expires_on", LocalDate.class), rs.getBoolean("blocked"));

    private final JdbcTemplate db;

    InventoryRepository(JdbcTemplate db) {
        this.db = db;
    }

    public long insertBatch(ReceiptLine line) {
        return db.queryForObject("""
                insert into inventory_batch(source_line_id, product_code, quantity, expires_on)
                values (?, ?, ?, ?) returning id
                """, Long.class, line.sourceLineId(), line.product().name(), line.quantity(), line.expiresOn());
    }

    public List<Batch> expiredBatches(LocalDate date) {
        return db.query("""
                select * from inventory_batch where expires_on < ? and quantity > 0
                order by product_code, expires_on, id
                """, BATCH, date);
    }

    public List<Batch> allBatches() {
        return db.query("select * from inventory_batch order by id", BATCH);
    }

    public List<Movement> movements() {
        return db.query("""
                select b.id, b.product_code, m.quantity, m.kind
                from inventory_movement m join inventory_batch b on b.id = m.batch_id
                order by m.id desc
                """, (rs, i) -> new Movement(rs.getLong("id"), Product.valueOf(rs.getString("product_code")),
                rs.getBigDecimal("quantity"), MovementKind.valueOf(rs.getString("kind"))));
    }

    public Balance balance(Product product, LocalDate date) {
        return db.queryForObject("""
                select s.threshold, s.version, s.critical,
                       coalesce((select sum(quantity) from inventory_batch
                           where product_code = s.product_code and expires_on >= ? and not blocked), 0) usable
                from inventory_stock s where s.product_code = ?
                """, (rs, i) -> new Balance(product, rs.getBigDecimal("usable"),
                rs.getBigDecimal("threshold"), rs.getLong("version"), rs.getBoolean("critical")),
                date, product.name());
    }

    public void recordCritical(Product product, Balance stored) {
        db.update("""
                insert into inventory_critical_event(product_code, usable_quantity, threshold)
                values (?, ?, ?)
                """, product.name(), stored.usable(), stored.threshold());
    }

    public List<Batch> usableBatches(Product product, LocalDate date) {
        return db.query("""
                select * from inventory_batch
                where product_code = ? and expires_on >= ? and not blocked
                order by expires_on, id
                """, BATCH, product.name(), date);
    }

    public long lock(Product product) {
        return db.queryForObject("select version from inventory_stock where product_code = ? for update",
                Long.class, product.name());
    }

    public void recordMovement(long batchId, MovementKind kind, BigDecimal delta) {
        db.update("insert into inventory_movement(batch_id, kind, quantity) values (?, ?, ?)",
                batchId, kind.name(), delta);
    }

    public void updateQuantity(long id, BigDecimal quantity) {
        db.update("update inventory_batch set quantity = ? where id = ?", quantity, id);
    }

    public void incrementVersion(Product product) {
        db.update("update inventory_stock set version = version + 1 where product_code = ?", product.name());
    }

    public void updateCritical(Product product, boolean critical) {
        db.update("update inventory_stock set critical = ? where product_code = ?", critical, product.name());
    }
}
