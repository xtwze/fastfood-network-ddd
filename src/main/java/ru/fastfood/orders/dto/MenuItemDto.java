package ru.fastfood.orders.dto;

import java.math.BigDecimal;

public record MenuItemDto(long id, String name, BigDecimal price) {}
