package ru.fastfood.purchasing.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.fastfood.purchasing.dto.PurchaseDto;
import ru.fastfood.purchasing.dto.PurchaseLineDto;
import ru.fastfood.purchasing.model.PurchaseEntity;
import ru.fastfood.purchasing.model.PurchaseStatus;

public interface PurchaseRepository extends JpaRepository<PurchaseEntity, Long> {
    @Query("""
            select new ru.fastfood.purchasing.dto.PurchaseDto(p.id, p.supplier, p.status)
            from PurchaseEntity p order by p.id desc
            """)
    List<PurchaseDto> findAllPurchases();

    @Query("""
            select new ru.fastfood.purchasing.dto.PurchaseDto(p.id, p.supplier, p.status)
            from PurchaseEntity p where p.id = :id
            """)
    Optional<PurchaseDto> findPurchase(@Param("id") long id);

    @Query(value = "select id from purchase where id = :id for update", nativeQuery = true)
    Optional<Long> lock(@Param("id") long id);

    @Query("""
            select new ru.fastfood.purchasing.dto.PurchaseLineDto(l.id, l.product, l.quantity, l.expiresOn)
            from PurchaseLineEntity l where l.purchaseId = :id order by l.id
            """)
    List<PurchaseLineDto> findLines(@Param("id") long id);

    @Modifying
    @Query(value = """
            insert into purchase_line(purchase_id, product_code, quantity) values (:id, :product, :quantity)
            """, nativeQuery = true)
    void insertLine(@Param("id") long id, @Param("product") String product, @Param("quantity") BigDecimal quantity);

    @Modifying
    @Query("delete from PurchaseLineEntity l where l.purchaseId = :id and l.id = :lineId")
    void deleteLine(@Param("id") long id, @Param("lineId") long lineId);

    @Modifying
    @Query("update PurchaseLineEntity l set l.expiresOn = :date where l.id = :lineId")
    void setExpiry(@Param("lineId") long lineId, @Param("date") LocalDate date);

    @Modifying
    @Query("update PurchaseEntity p set p.status = :status where p.id = :id")
    void setStatus(@Param("id") long id, @Param("status") PurchaseStatus status);
}
