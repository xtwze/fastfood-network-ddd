package ru.fastfood.orders.dto;

import java.util.List;

public record KitchenTicketDto(OrderDto order, List<OrderLineDto> lines) {}
