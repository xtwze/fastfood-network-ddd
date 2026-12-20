package ru.fastfood.orders;

class OrderRejected extends RuntimeException {
    OrderRejected(String message) {
        super(message);
    }
}
