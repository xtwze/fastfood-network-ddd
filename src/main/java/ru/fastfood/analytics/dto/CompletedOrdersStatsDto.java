package ru.fastfood.analytics.dto;

import java.math.BigDecimal;

public record CompletedOrdersStatsDto(long count, BigDecimal total) {}
