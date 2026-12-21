package ru.fastfood.inventory.model;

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
@Table(name = "inventory_count")
public class StockCountEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(name = "product_code")
    private Product product;

    private long stockVersion;

    protected StockCountEntity() {}

    public StockCountEntity(Product product, long stockVersion) {
        this.product = product;
        this.stockVersion = stockVersion;
    }

    public Long getId() {
        return id;
    }
}
