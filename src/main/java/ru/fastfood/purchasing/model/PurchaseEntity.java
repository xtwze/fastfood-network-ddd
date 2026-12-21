package ru.fastfood.purchasing.model;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "purchase")
public class PurchaseEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String supplier;

    @Enumerated(EnumType.STRING)
    private PurchaseStatus status;

    protected PurchaseEntity() {}

    public PurchaseEntity(String supplier, PurchaseStatus status) {
        this.supplier = supplier;
        this.status = status;
    }

    public Long getId() {
        return id;
    }
}
