package ru.fastfood.purchasing.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import ru.fastfood.Product;

@Entity
@Table(name = "purchase_line")
public class PurchaseLineEntity {
    @Id
    private Long id;

    private long purchaseId;

    @Enumerated(EnumType.STRING)
    @Column(name = "product_code")
    private Product product;

    private BigDecimal quantity;
    private LocalDate expiresOn;

    protected PurchaseLineEntity() {}
}
