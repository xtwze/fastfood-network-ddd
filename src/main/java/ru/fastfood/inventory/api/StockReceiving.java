package ru.fastfood.inventory.api;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import ru.fastfood.Product;

public interface StockReceiving {
    record ReceiptLine(long sourceLineId, Product product, BigDecimal quantity, LocalDate expiresOn) {}

    void receive(List<ReceiptLine> lines);
}
