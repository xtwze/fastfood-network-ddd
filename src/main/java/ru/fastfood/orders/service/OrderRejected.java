package ru.fastfood.orders.service;

public class OrderRejected extends RuntimeException {
    public OrderRejected(String message) {
        super(message);
    }
}
