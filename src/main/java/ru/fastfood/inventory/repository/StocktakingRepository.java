package ru.fastfood.inventory.repository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import ru.fastfood.Product;
import ru.fastfood.inventory.model.StockCountEntity;
import ru.fastfood.inventory.model.StockData.Count;
import ru.fastfood.inventory.model.StockData.CountLine;

public interface StocktakingRepository extends Repository<StockCountEntity, Long> {
    String COUNTS = """
            select id, product_code as "productCode", stock_version as version, applied_at is not null as applied
            from inventory_count
            """;

    StockCountEntity save(StockCountEntity count);

    @Modifying
    @Query(value = """
            insert into inventory_count_line(count_id, batch_id, expected, actual)
            values (:id, :batchId, :expected, :actual)
            """, nativeQuery = true)
    void addLine(@Param("id") long id, @Param("batchId") long batchId, @Param("expected") BigDecimal expected,
                 @Param("actual") BigDecimal actual);

    @Query(value = COUNTS + " where id = :id", nativeQuery = true)
    Optional<CountRow> findRow(@Param("id") long id);

    default Optional<Count> find(long id) {
        return findRow(id).map(CountRow::toCount);
    }

    @Query(value = COUNTS + " order by id desc limit 20", nativeQuery = true)
    List<CountRow> findRecentRows();

    default List<Count> recentCounts() {
        return findRecentRows().stream().map(CountRow::toCount).toList();
    }

    @Query(value = """
            select batch_id, expected, actual from inventory_count_line where count_id = :id order by batch_id
            """, nativeQuery = true)
    List<CountLine> lines(@Param("id") long id);

    @Modifying
    @Query(value = "update inventory_count set applied_at = current_timestamp where id = :id", nativeQuery = true)
    void markApplied(@Param("id") long id);

    interface CountRow {
        long getId();
        String getProductCode();
        long getVersion();
        boolean isApplied();

        default Count toCount() {
            return new Count(getId(), Product.valueOf(getProductCode()), getVersion(), isApplied());
        }
    }
}
