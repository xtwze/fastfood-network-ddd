package ru.fastfood.inventory.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import ru.fastfood.Product;

@Entity
@Table(name = "inventory_batch")
public class InventoryBatchEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private long sourceLineId;

    @Enumerated(EnumType.STRING)
    @Column(name = "product_code")
    private Product product;

    private BigDecimal quantity;
    private LocalDate expiresOn;
    private boolean blocked;

    protected InventoryBatchEntity() {}

    public InventoryBatchEntity(long sourceLineId, Product product, BigDecimal quantity, LocalDate expiresOn) {
        this.sourceLineId = sourceLineId;
        this.product = product;
        this.quantity = quantity;
        this.expiresOn = expiresOn;
    }

    public Long getId() {
        return id;
    }
}
