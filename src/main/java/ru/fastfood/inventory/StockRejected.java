package ru.fastfood.inventory;

class StockRejected extends RuntimeException {
    StockRejected(String message) {
        super(message);
    }
}
