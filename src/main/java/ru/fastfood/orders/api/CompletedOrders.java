package ru.fastfood.orders.api;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public interface CompletedOrders {
    record Entry(long orderId, Instant issuedAt, BigDecimal total) {}

    List<Entry> pending();

    void markExported(long orderId);
}
