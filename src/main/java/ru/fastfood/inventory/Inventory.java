package ru.fastfood.inventory;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ru.fastfood.Product;
import ru.fastfood.inventory.api.StockReceiving;
import ru.fastfood.inventory.api.StockShortage;

@Service
class Inventory implements StockReceiving, StockShortage {
    record Batch(long id, Product product, BigDecimal quantity, LocalDate expiresOn, boolean blocked) {
        public boolean usableOn(LocalDate date) {
            return !blocked && !expiresOn.isBefore(date);
        }
    }

    enum MovementKind {
        RECEIPT("Поступление"), CONSUMPTION("Расход по FEFO"),
        EXPIRY("Списание просрочки"), ADJUSTMENT("Корректировка");

        private final String label;

        MovementKind(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    record Movement(long batchId, Product product, BigDecimal quantity, MovementKind kind) {}

    record Balance(Product product, BigDecimal usable, BigDecimal threshold, long version, boolean critical) {
        BigDecimal suggestedQuantity() {
            return threshold.subtract(usable);
        }
    }

    record Overview(LocalDate date, List<Balance> balances, List<Batch> batches, List<Movement> movements) {}

    private static final BigDecimal MAX_QUANTITY = new BigDecimal("999999999.999");
    private static final RowMapper<Batch> BATCH = (rs, i) -> new Batch(rs.getLong("id"),
            Product.valueOf(rs.getString("product_code")), rs.getBigDecimal("quantity"),
            rs.getObject("expires_on", LocalDate.class), rs.getBoolean("blocked"));

    private final JdbcTemplate db;
    private final Clock clock;

    Inventory(JdbcTemplate db, Clock clock) {
        this.db = db;
        this.clock = clock;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void receive(List<ReceiptLine> lines) {
        // Один порядок блокировок для всех операций, затрагивающих несколько продуктов.
        List<Product> products = lines.stream().map(ReceiptLine::product).distinct().sorted().toList();
        products.forEach(this::lock);
        LocalDate date = today();
        for (ReceiptLine line : lines) {
            Long batchId = db.queryForObject("""
                    insert into inventory_batch(source_line_id, product_code, quantity, expires_on)
                    values (?, ?, ?, ?) returning id
                    """, Long.class, line.sourceLineId(), line.product().name(), line.quantity(), line.expiresOn());
            recordMovement(batchId, MovementKind.RECEIPT, line.quantity());
        }
        products.forEach(product -> stockChanged(product, date));
    }

    @Transactional
    public void consume(Product product, BigDecimal quantity) {
        validateQuantity(quantity);
        if (quantity.signum() == 0) {
            throw new StockRejected("Расход должен быть больше нуля.");
        }

        lock(product);
        LocalDate date = today();
        List<Batch> available = usableBatches(product, date).stream()
                .filter(batch -> batch.quantity().signum() > 0).toList();
        BigDecimal total = available.stream().map(Batch::quantity).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (total.compareTo(quantity) < 0) {
            throw new StockRejected("Недостаточно пригодного запаса.");
        }

        BigDecimal remaining = quantity;
        for (Batch batch : available) {
            BigDecimal consumed = batch.quantity().min(remaining);
            setQuantity(batch, batch.quantity().subtract(consumed), MovementKind.CONSUMPTION);
            remaining = remaining.subtract(consumed);
            if (remaining.signum() == 0) {
                break;
            }
        }
        stockChanged(product, date);
    }

    @Transactional
    public int writeOffExpired() {
        for (Product product : Product.values()) {
            lock(product);
        }
        LocalDate date = today();
        List<Batch> expired = db.query("""
                select * from inventory_batch where expires_on < ? and quantity > 0
                order by product_code, expires_on, id
                """, BATCH, date);
        expired.forEach(batch -> setQuantity(batch, BigDecimal.ZERO, MovementKind.EXPIRY));
        expired.stream().map(Batch::product).distinct().forEach(product -> stockChanged(product, date));
        return expired.size();
    }

    @Transactional
    public Overview overview() {
        for (Product product : Product.values()) {
            lock(product);
        }
        LocalDate date = today();
        List<Balance> balances = Arrays.stream(Product.values())
                .map(product -> refreshCritical(product, date)).toList();
        List<Batch> batches = db.query("select * from inventory_batch order by id", BATCH);
        List<Movement> movements = db.query("""
                select b.id, b.product_code, m.quantity, m.kind
                from inventory_movement m join inventory_batch b on b.id = m.batch_id
                order by m.id desc
                """, (rs, i) -> new Movement(rs.getLong("id"), Product.valueOf(rs.getString("product_code")),
                rs.getBigDecimal("quantity"), MovementKind.valueOf(rs.getString("kind"))));
        return new Overview(date, balances, batches, movements);
    }

    @Override
    @Transactional
    public Optional<BigDecimal> suggestedPurchase(Product product) {
        lock(product);
        Balance balance = refreshCritical(product, today());
        return balance.critical() ? Optional.of(balance.suggestedQuantity()) : Optional.empty();
    }

    List<Batch> usableBatches(Product product, LocalDate date) {
        return db.query("""
                select * from inventory_batch
                where product_code = ? and expires_on >= ? and not blocked
                order by expires_on, id
                """, BATCH, product.name(), date);
    }

    long lock(Product product) {
        return db.queryForObject("select version from inventory_stock where product_code = ? for update",
                Long.class, product.name());
    }

    void setQuantity(Batch batch, BigDecimal quantity, MovementKind kind) {
        BigDecimal delta = quantity.subtract(batch.quantity());
        if (delta.signum() != 0) {
            db.update("update inventory_batch set quantity = ? where id = ?", quantity, batch.id());
            recordMovement(batch.id(), kind, delta);
        }
    }

    void stockChanged(Product product, LocalDate date) {
        db.update("update inventory_stock set version = version + 1 where product_code = ?", product.name());
        refreshCritical(product, date);
    }

    LocalDate today() {
        return LocalDate.now(clock);
    }

    static void validateQuantity(BigDecimal quantity) {
        if (quantity.signum() < 0 || quantity.scale() > 3 || quantity.compareTo(MAX_QUANTITY) > 0) {
            throw new StockRejected("Введите количество от 0 до 999999999,999 кг с точностью до 0,001 кг.");
        }
    }

    private Balance refreshCritical(Product product, LocalDate date) {
        Balance stored = db.queryForObject("""
                select s.threshold, s.version, s.critical,
                       coalesce((select sum(quantity) from inventory_batch
                           where product_code = s.product_code and expires_on >= ? and not blocked), 0) usable
                from inventory_stock s where s.product_code = ?
                """, (rs, i) -> new Balance(product, rs.getBigDecimal("usable"),
                rs.getBigDecimal("threshold"), rs.getLong("version"), rs.getBoolean("critical")),
                date, product.name());

        boolean critical = stored.usable().compareTo(stored.threshold()) < 0;
        if (critical != stored.critical()) {
            db.update("update inventory_stock set critical = ? where product_code = ?", critical, product.name());
            if (critical) {
                db.update("""
                        insert into inventory_critical_event(product_code, usable_quantity, threshold)
                        values (?, ?, ?)
                        """, product.name(), stored.usable(), stored.threshold());
            }
        }
        return new Balance(product, stored.usable(), stored.threshold(), stored.version(), critical);
    }

    private void recordMovement(long batchId, MovementKind kind, BigDecimal delta) {
        db.update("insert into inventory_movement(batch_id, kind, quantity) values (?, ?, ?)",
                batchId, kind.name(), delta);
    }
}
