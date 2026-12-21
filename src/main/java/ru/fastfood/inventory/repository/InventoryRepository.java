package ru.fastfood.inventory.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import ru.fastfood.Product;
import ru.fastfood.inventory.model.InventoryBatchEntity;
import ru.fastfood.inventory.model.StockData.Balance;
import ru.fastfood.inventory.model.StockData.Batch;
import ru.fastfood.inventory.model.StockData.Movement;
import ru.fastfood.inventory.model.StockData.MovementKind;

public interface InventoryRepository extends Repository<InventoryBatchEntity, Long> {
    InventoryBatchEntity save(InventoryBatchEntity batch);

    @Query("""
            select new ru.fastfood.inventory.model.StockData$Batch(b.id, b.product, b.quantity, b.expiresOn, b.blocked)
            from InventoryBatchEntity b where b.expiresOn < :date and b.quantity > 0
            order by b.product, b.expiresOn, b.id
            """)
    List<Batch> expiredBatches(@Param("date") LocalDate date);

    @Query("""
            select new ru.fastfood.inventory.model.StockData$Batch(b.id, b.product, b.quantity, b.expiresOn, b.blocked)
            from InventoryBatchEntity b order by b.id
            """)
    List<Batch> allBatches();

    @Query(value = """
            select b.id as "batchId", b.product_code as "productCode", m.quantity, m.kind
            from inventory_movement m join inventory_batch b on b.id = m.batch_id
            order by m.id desc
            """, nativeQuery = true)
    List<MovementRow> movementRows();

    default List<Movement> movements() {
        return movementRows().stream()
                .map(row -> new Movement(row.getBatchId(), Product.valueOf(row.getProductCode()),
                        row.getQuantity(), MovementKind.valueOf(row.getKind())))
                .toList();
    }

    @Query(value = """
            select s.threshold, s.version, s.critical,
                   coalesce((select sum(quantity) from inventory_batch
                       where product_code = s.product_code and expires_on >= :date and not blocked), 0) usable
            from inventory_stock s where s.product_code = :product
            """, nativeQuery = true)
    BalanceRow findBalance(@Param("product") String product, @Param("date") LocalDate date);

    default Balance balance(Product product, LocalDate date) {
        BalanceRow row = findBalance(product.name(), date);
        return new Balance(product, row.getUsable(), row.getThreshold(), row.getVersion(), row.isCritical());
    }

    @Modifying
    @Query(value = """
            insert into inventory_critical_event(product_code, usable_quantity, threshold)
            values (:product, :usable, :threshold)
            """, nativeQuery = true)
    void recordCritical(@Param("product") String product, @Param("usable") BigDecimal usable,
                        @Param("threshold") BigDecimal threshold);

    @Query("""
            select new ru.fastfood.inventory.model.StockData$Batch(b.id, b.product, b.quantity, b.expiresOn, b.blocked)
            from InventoryBatchEntity b where b.product = :product and b.expiresOn >= :date and not b.blocked
            order by b.expiresOn, b.id
            """)
    List<Batch> usableBatches(@Param("product") Product product, @Param("date") LocalDate date);

    @Query(value = "select version from inventory_stock where product_code = :product for update", nativeQuery = true)
    long lock(@Param("product") String product);

    @Modifying
    @Query(value = "insert into inventory_movement(batch_id, kind, quantity) values (:batchId, :kind, :delta)",
            nativeQuery = true)
    void recordMovement(@Param("batchId") long batchId, @Param("kind") String kind, @Param("delta") BigDecimal delta);

    @Modifying
    @Query("update InventoryBatchEntity b set b.quantity = :quantity where b.id = :id")
    void updateQuantity(@Param("id") long id, @Param("quantity") BigDecimal quantity);

    @Modifying
    @Query(value = "update inventory_stock set version = version + 1 where product_code = :product",
            nativeQuery = true)
    void incrementVersion(@Param("product") String product);

    @Modifying
    @Query(value = "update inventory_stock set critical = :critical where product_code = :product", nativeQuery = true)
    void updateCritical(@Param("product") String product, @Param("critical") boolean critical);

    interface MovementRow {
        long getBatchId();
        String getProductCode();
        BigDecimal getQuantity();
        String getKind();
    }

    interface BalanceRow {
        BigDecimal getUsable();
        BigDecimal getThreshold();
        long getVersion();
        boolean isCritical();
    }
}
