package ru.fastfood.inventory.dto;

import java.time.LocalDate;
import java.util.List;

import ru.fastfood.inventory.model.StockData.Balance;
import ru.fastfood.inventory.model.StockData.Batch;
import ru.fastfood.inventory.model.StockData.Movement;

public record InventoryOverviewDto(LocalDate date, List<Balance> balances, List<Batch> batches,
                                   List<Movement> movements) {}
