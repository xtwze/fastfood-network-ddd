package ru.fastfood.purchasing;

import static ru.fastfood.purchasing.PurchaseStatus.*;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.fastfood.Product;
import ru.fastfood.inventory.api.StockReceiving;
import ru.fastfood.inventory.api.StockReceiving.ReceiptLine;

@Service
class Purchasing {
    static final List<String> SUPPLIERS = List.of("Основной поставщик", "Резервный поставщик");

    record Purchase(long id, String supplier, PurchaseStatus status) {}
    record Line(long id, Product product, BigDecimal quantity, LocalDate expiresOn) {}

    private static final RowMapper<Purchase> PURCHASE = (rs, i) -> new Purchase(
            rs.getLong("id"), rs.getString("supplier"), PurchaseStatus.valueOf(rs.getString("status")));

    private final JdbcTemplate db;
    private final SupplierPort supplierPort;
    private final StockReceiving stock;
    private final Clock clock;

    Purchasing(JdbcTemplate db, SupplierPort supplierPort, StockReceiving stock, Clock clock) {
        this.db = db;
        this.supplierPort = supplierPort;
        this.stock = stock;
        this.clock = clock;
    }

    List<Purchase> all() {
        return db.query("select * from purchase order by id desc", PURCHASE);
    }

    Purchase get(long id) {
        return find(id, false);
    }

    List<Line> lines(long id) {
        return db.query("select * from purchase_line where purchase_id = ? order by id", (rs, i) ->
                new Line(rs.getLong("id"), Product.valueOf(rs.getString("product_code")),
                        rs.getBigDecimal("quantity"), rs.getObject("expires_on", LocalDate.class)), id);
    }

    long create(String supplier) {
        if (!SUPPLIERS.contains(supplier)) {
            throw new PurchaseRejected("Выберите поставщика из списка.");
        }
        return db.queryForObject("insert into purchase(supplier, status) values (?, ?) returning id",
                Long.class, supplier, DRAFT.name());
    }

    @Transactional
    public long createWithLine(String supplier, Product product, BigDecimal quantity) {
        long id = create(supplier);
        addLine(id, product, quantity);
        return id;
    }

    @Transactional
    public void addLine(long id, Product product, BigDecimal quantity) {
        require(id, DRAFT);
        if (quantity.signum() <= 0 || quantity.scale() > 3
                || quantity.compareTo(new BigDecimal("999999999.999")) > 0) {
            throw new PurchaseRejected("Введите положительное количество с точностью до 0,001 кг.");
        }
        db.update("insert into purchase_line(purchase_id, product_code, quantity) values (?, ?, ?)",
                id, product.name(), quantity);
    }

    @Transactional
    public void removeLine(long id, long lineId) {
        require(id, DRAFT);
        db.update("delete from purchase_line where purchase_id = ? and id = ?", id, lineId);
    }

    @Transactional
    public void send(long id) {
        require(id, DRAFT);
        if (lines(id).isEmpty()) {
            throw new PurchaseRejected("Добавьте хотя бы одну позицию.");
        }
        setStatus(id, SENT);
    }

    @Transactional
    public void checkReply(long id) {
        // поставщика можно подменить в тесте, переходы статусов остаются здесь
        Purchase purchase = require(id, SENT);
        PurchaseStatus status = switch (supplierPort.replyTo(id, purchase.supplier())) {
            case CONFIRMED -> CONFIRMED;
            case REFUSED -> REFUSED;
        };
        setStatus(id, status);
    }

    @Transactional
    public void ship(long id) {
        require(id, CONFIRMED);
        setStatus(id, SHIPPED);
    }

    @Transactional
    public void arrive(long id) {
        require(id, SHIPPED);
        setStatus(id, ARRIVED);
    }

    // срок годности записываем отдельно для каждой строки поставки
    @Transactional
    public void passInspection(long id, Map<Long, LocalDate> dates) {
        require(id, ARRIVED);
        LocalDate today = LocalDate.now(clock);
        for (Line line : lines(id)) {
            LocalDate date = dates.get(line.id());
            if (date == null || date.isBefore(today)) {
                throw new PurchaseRejected("Укажите действующий срок годности для каждой партии.");
            }
            db.update("update purchase_line set expires_on = ? where id = ?", date, line.id());
        }
        setStatus(id, PASSED);
    }

    @Transactional
    public void failInspection(long id) {
        require(id, ARRIVED);
        setStatus(id, FAILED);
    }

    @Transactional
    public void accept(long id) {
        // блокировка закупки держится до конца транзакции, второй запрос дождётся первого
        require(id, PASSED);
        List<ReceiptLine> receipt = lines(id).stream()
                .map(line -> new ReceiptLine(line.id(), line.product(), line.quantity(), line.expiresOn()))
                .toList();
        setStatus(id, ACCEPTED);
        // если склад не запишет хотя бы одну партию, статус приёмки тоже откатится
        stock.receive(receipt);
    }

    @Transactional
    public void startReturn(long id) {
        require(id, FAILED);
        setStatus(id, RETURN_PENDING);
    }

    @Transactional
    public void finishReturn(long id) {
        require(id, RETURN_PENDING);
        setStatus(id, RETURNED);
    }

    private Purchase require(long id, PurchaseStatus expected) {
        Purchase purchase = find(id, true);
        if (purchase.status() != expected) {
            throw new PurchaseRejected("Действие недоступно для статуса «" + purchase.status().label() + "».");
        }
        return purchase;
    }

    private Purchase find(long id, boolean lock) {
        String sql = "select * from purchase where id = ?" + (lock ? " for update" : "");
        return db.query(sql, PURCHASE, id).stream().findFirst()
                .orElseThrow(() -> new PurchaseRejected("Закупка не найдена."));
    }

    private void setStatus(long id, PurchaseStatus status) {
        db.update("update purchase set status = ? where id = ?", status.name(), id);
    }
}
