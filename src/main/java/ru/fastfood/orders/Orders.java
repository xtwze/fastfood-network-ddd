package ru.fastfood.orders;

import static ru.fastfood.orders.OrderStatus.*;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class Orders {
    record Order(long id, OrderStatus status) {}
    record MenuItem(long id, String name, BigDecimal price) {}
    record Line(long id, String name, BigDecimal price, int quantity, boolean ready) {
        public BigDecimal subtotal() {
            return price.multiply(BigDecimal.valueOf(quantity));
        }
    }

    private static final RowMapper<Order> ORDER = (rs, i) -> new Order(
            rs.getLong("id"), OrderStatus.valueOf(rs.getString("status")));

    private final JdbcTemplate db;
    private final OrderOutbox outbox;
    private final Clock clock;

    Orders(JdbcTemplate db, OrderOutbox outbox, Clock clock) {
        this.db = db;
        this.outbox = outbox;
        this.clock = clock;
    }

    long create() {
        return db.queryForObject("insert into customer_order(status) values ('DRAFT') returning id", Long.class);
    }

    List<Order> all() {
        return db.query("select id, status from customer_order order by id desc", ORDER);
    }

    Order get(long id) {
        return find(id, false);
    }

    List<MenuItem> menu() {
        return db.query("select * from menu_item order by id",
                (rs, i) -> new MenuItem(rs.getLong("id"), rs.getString("name"), rs.getBigDecimal("price")));
    }

    List<Line> lines(long id) {
        return db.query("""
                select l.id, coalesce(l.frozen_name, m.name) as name, coalesce(l.frozen_price, m.price) as price,
                       l.quantity, l.ready
                from customer_order_line l join menu_item m on m.id = l.menu_item_id
                where l.order_id = ? order by l.id
                """, (rs, i) -> new Line(rs.getLong("id"), rs.getString("name"), rs.getBigDecimal("price"),
                rs.getInt("quantity"), rs.getBoolean("ready")), id);
    }

    @Transactional
    public void add(long id, long menuId, int quantity) {
        require(id, DRAFT);
        validateQuantity(quantity);
        int inserted = db.update("""
                insert into customer_order_line(order_id, menu_item_id, quantity)
                select ?, id, ? from menu_item where id = ?
                on conflict(order_id, menu_item_id)
                do update set quantity = customer_order_line.quantity + excluded.quantity
                where customer_order_line.quantity + excluded.quantity <= 99
                """, id, quantity, menuId);
        if (inserted == 0) {
            throw new OrderRejected("Проверьте блюдо и количество. Максимум — 99 порций одной позиции.");
        }
    }

    @Transactional
    public void changeQuantity(long id, long line, int quantity) {
        require(id, DRAFT);
        validateQuantity(quantity);
        requireLine(db.update("update customer_order_line set quantity = ? where order_id = ? and id = ?",
                quantity, id, line));
    }

    @Transactional
    public void remove(long id, long line) {
        require(id, DRAFT);
        requireLine(db.update("delete from customer_order_line where order_id = ? and id = ?", id, line));
    }

    @Transactional
    public void place(long id) {
        require(id, DRAFT);
        // после передачи на кухню изменение меню уже не меняет название и цену в заказе
        if (freezeLines(id) == 0) {
            throw new OrderRejected("Добавьте хотя бы одну позицию.");
        }
        setStatus(id, PLACED);
    }

    @Transactional
    public void start(long id) {
        require(id, PLACED);
        setStatus(id, COOKING);
    }

    // готовность отмечаем по позициям, заказ станет готовым после последней
    @Transactional
    public void ready(long id, long line) {
        require(id, COOKING);
        requireLine(db.update("update customer_order_line set ready = true where order_id = ? and id = ?",
                id, line));
        boolean hasPending = Boolean.TRUE.equals(db.queryForObject("""
                select exists(select 1 from customer_order_line where order_id = ? and not ready)
                """, Boolean.class, id));
        if (!hasPending) {
            setStatus(id, READY);
        }
    }

    @Transactional
    public void issue(long id) {
        require(id, READY);
        Instant now = clock.instant();
        db.update("update customer_order set status = ?, issued_at = ? where id = ?",
                ISSUED.name(), now.atOffset(ZoneOffset.UTC), id);
        // выдачу и факт для отчёта сохраняем вместе, чтобы очередь пережила перезапуск
        outbox.enqueue(id, now, total(lines(id)));
    }

    @Transactional
    public void cancel(long id) {
        OrderStatus status = find(id, true).status();
        if (!status.canCancel()) {
            throw new OrderRejected("Отмена доступна только до начала приготовления.");
        }
        if (status == DRAFT) {
            freezeLines(id);
        }
        setStatus(id, CANCELED);
    }

    static BigDecimal total(List<Line> lines) {
        return lines.stream().map(Line::subtotal).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private int freezeLines(long id) {
        return db.update("""
                update customer_order_line l set frozen_name = m.name, frozen_price = m.price
                from menu_item m where l.menu_item_id = m.id and l.order_id = ?
                """, id);
    }

    private Order find(long id, boolean lock) {
        String sql = "select id, status from customer_order where id = ?" + (lock ? " for update" : "");
        return db.query(sql, ORDER, id).stream().findFirst()
                .orElseThrow(() -> new OrderRejected("Заказ не найден."));
    }

    private void require(long id, OrderStatus expected) {
        Order order = find(id, true);
        if (order.status() != expected) {
            throw new OrderRejected("Действие недоступно для статуса «" + order.status().label() + "».");
        }
    }

    private void setStatus(long id, OrderStatus status) {
        db.update("update customer_order set status = ? where id = ?", status.name(), id);
    }

    private void validateQuantity(int quantity) {
        if (quantity < 1 || quantity > 99) {
            throw new OrderRejected("Количество должно быть от 1 до 99.");
        }
    }

    private void requireLine(int changed) {
        if (changed == 0) {
            throw new OrderRejected("Позиция не найдена в этом заказе.");
        }
    }
}
