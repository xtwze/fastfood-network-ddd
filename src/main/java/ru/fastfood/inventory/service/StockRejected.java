package ru.fastfood.inventory.service;

public class StockRejected extends RuntimeException {
    StockRejected(String message) {
        super(message);
    }
}
