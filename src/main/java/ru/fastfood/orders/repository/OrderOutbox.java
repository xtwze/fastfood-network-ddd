package ru.fastfood.orders.repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;
import ru.fastfood.orders.api.CompletedOrders;
import ru.fastfood.orders.model.CompletedOrderEntry;

public interface OrderOutbox extends Repository<CompletedOrderEntry, Long>, CompletedOrders {
    @Modifying
    @Query(value = """
            insert into completed_order_outbox(order_id, issued_at, total) values (:orderId, :issuedAt, :total)
            """, nativeQuery = true)
    void enqueue(@Param("orderId") long orderId, @Param("issuedAt") Instant issuedAt, @Param("total") BigDecimal total);

    List<CompletedOrderEntry> findFirst100ByExportedAtIsNullOrderByOrderIdAsc();

    @Override
    default List<Entry> pending() {
        return findFirst100ByExportedAtIsNullOrderByOrderIdAsc().stream()
                .map(row -> new Entry(row.getOrderId(), row.getIssuedAt(), row.getTotal()))
                .toList();
    }

    @Override
    @Transactional
    @Modifying
    @Query(value = """
            update completed_order_outbox set exported_at = current_timestamp
            where order_id = :orderId and exported_at is null
            """, nativeQuery = true)
    void markExported(@Param("orderId") long orderId);
}
