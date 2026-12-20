package ru.fastfood.purchasing;

class PurchaseRejected extends RuntimeException {
    PurchaseRejected(String message) {
        super(message);
    }
}
