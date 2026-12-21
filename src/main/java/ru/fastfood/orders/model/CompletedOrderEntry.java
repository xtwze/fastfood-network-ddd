package ru.fastfood.orders.model;

import java.math.BigDecimal;
import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "completed_order_outbox")
public class CompletedOrderEntry {
    @Id
    @Column(name = "order_id")
    private Long orderId;

    private Instant issuedAt;
    private BigDecimal total;
    private Instant exportedAt;

    protected CompletedOrderEntry() {}

    public Long getOrderId() {
        return orderId;
    }

    public Instant getIssuedAt() {
        return issuedAt;
    }

    public BigDecimal getTotal() {
        return total;
    }
}
