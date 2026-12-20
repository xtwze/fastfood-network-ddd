package ru.fastfood;

public enum Product {
    BEEF("Говядина"),
    POTATO("Картофель"),
    TOMATO("Томаты");

    private final String label;

    Product(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
