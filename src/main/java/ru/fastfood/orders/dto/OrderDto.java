package ru.fastfood.orders.dto;

import ru.fastfood.orders.model.OrderStatus;

public record OrderDto(long id, OrderStatus status) {}
