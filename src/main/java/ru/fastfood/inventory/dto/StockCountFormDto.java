package ru.fastfood.inventory.dto;

import java.util.List;

import ru.fastfood.inventory.model.StockData.Batch;

public record StockCountFormDto(long version, List<Batch> batches) {}
