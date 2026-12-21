package ru.fastfood.orders.dto;

import java.math.BigDecimal;

public record OrderLineDto(long id, String name, BigDecimal price, int quantity, boolean ready) {
    public BigDecimal subtotal() {
        return price.multiply(BigDecimal.valueOf(quantity));
    }
}
