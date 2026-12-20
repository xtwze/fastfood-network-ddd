package ru.fastfood.inventory.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import ru.fastfood.Product;

public final class StockData {
    private StockData() {}

    public record Batch(long id, Product product, BigDecimal quantity, LocalDate expiresOn, boolean blocked) {
        public boolean usableOn(LocalDate date) {
            return !blocked && !expiresOn.isBefore(date);
        }
    }

    public enum MovementKind {
        RECEIPT("Поступление"), CONSUMPTION("Расход по FEFO"),
        EXPIRY("Списание просрочки"), ADJUSTMENT("Корректировка");

        private final String label;

        MovementKind(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public record Movement(long batchId, Product product, BigDecimal quantity, MovementKind kind) {}

    public record Balance(Product product, BigDecimal usable, BigDecimal threshold, long version, boolean critical) {
        public BigDecimal suggestedQuantity() {
            return threshold.subtract(usable);
        }
    }

    public record Count(long id, Product product, long version, boolean applied) {}

    public record CountLine(long batchId, BigDecimal expected, BigDecimal actual) {
        public BigDecimal difference() {
            return actual.subtract(expected);
        }
    }
}
