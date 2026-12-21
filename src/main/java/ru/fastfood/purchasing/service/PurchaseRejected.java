package ru.fastfood.purchasing.service;

public class PurchaseRejected extends RuntimeException {
    public PurchaseRejected(String message) {
        super(message);
    }
}
