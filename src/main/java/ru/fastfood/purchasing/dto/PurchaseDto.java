package ru.fastfood.purchasing.dto;

import ru.fastfood.purchasing.model.PurchaseStatus;

public record PurchaseDto(long id, String supplier, PurchaseStatus status) {}
