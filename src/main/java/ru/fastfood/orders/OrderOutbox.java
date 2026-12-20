package ru.fastfood.orders;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import ru.fastfood.orders.api.CompletedOrders;

@Repository
class OrderOutbox implements CompletedOrders {
    private final JdbcTemplate db;

    OrderOutbox(JdbcTemplate db) {
        this.db = db;
    }

    void enqueue(long orderId, Instant issuedAt, BigDecimal total) {
        db.update("insert into completed_order_outbox(order_id, issued_at, total) values (?, ?, ?)",
                orderId, issuedAt.atOffset(ZoneOffset.UTC), total);
    }

    @Override
    public List<Entry> pending() {
        return db.query("""
                select order_id, issued_at, total from completed_order_outbox
                where exported_at is null order by order_id limit 100
                """, (rs, i) -> new Entry(rs.getLong("order_id"),
                rs.getObject("issued_at", OffsetDateTime.class).toInstant(), rs.getBigDecimal("total")));
    }

    @Override
    public void markExported(long orderId) {
        db.update("""
                update completed_order_outbox set exported_at = current_timestamp
                where order_id = ? and exported_at is null
                """, orderId);
    }
}
