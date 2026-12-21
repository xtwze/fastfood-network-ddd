package ru.fastfood.orders.model;

import java.time.Instant;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "customer_order")
public class CustomerOrder {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    private OrderStatus status = OrderStatus.DRAFT;

    private Instant issuedAt;

    public CustomerOrder() {}

    public Long getId() {
        return id;
    }

    public OrderStatus getStatus() {
        return status;
    }

    public void changeStatus(OrderStatus status) {
        this.status = status;
    }

    public void issue(Instant timestamp) {
        status = OrderStatus.ISSUED;
        issuedAt = timestamp;
    }
}
