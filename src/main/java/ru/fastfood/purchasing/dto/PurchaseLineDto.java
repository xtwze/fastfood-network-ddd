package ru.fastfood.purchasing.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

import ru.fastfood.Product;

public record PurchaseLineDto(long id, Product product, BigDecimal quantity, LocalDate expiresOn) {}
