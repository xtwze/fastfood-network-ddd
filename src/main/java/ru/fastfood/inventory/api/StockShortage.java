package ru.fastfood.inventory.api;

import java.math.BigDecimal;
import java.util.Optional;
import ru.fastfood.Product;

public interface StockShortage {
    Optional<BigDecimal> suggestedPurchase(Product product);
}
