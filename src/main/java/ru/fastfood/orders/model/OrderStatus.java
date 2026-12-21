package ru.fastfood.orders.model;

public enum OrderStatus {
    DRAFT("Черновик"), PLACED("На кухне"), COOKING("Готовится"),
    READY("Готов"), ISSUED("Выдан"), CANCELED("Отменён");

    private final String label;

    OrderStatus(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public boolean canCancel() {
        return this == DRAFT || this == PLACED;
    }
}
