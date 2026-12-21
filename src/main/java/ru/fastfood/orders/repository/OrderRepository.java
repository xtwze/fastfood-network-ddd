package ru.fastfood.orders.repository;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import ru.fastfood.orders.dto.MenuItemDto;
import ru.fastfood.orders.dto.OrderLineDto;
import ru.fastfood.orders.model.CustomerOrder;

public interface OrderRepository extends JpaRepository<CustomerOrder, Long> {
    List<CustomerOrder> findAllByOrderByIdDesc();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from CustomerOrder o where o.id = :id")
    Optional<CustomerOrder> findForUpdate(@Param("id") long id);

    @Query(value = "select id, name, price from menu_item order by id", nativeQuery = true)
    List<MenuItemDto> findMenu();

    @Query(value = """
            select l.id, coalesce(l.frozen_name, m.name) as name, coalesce(l.frozen_price, m.price) as price,
                   l.quantity, l.ready
            from customer_order_line l join menu_item m on m.id = l.menu_item_id
            where l.order_id = :id order by l.id
            """, nativeQuery = true)
    List<OrderLineDto> findLines(@Param("id") long id);

    @Modifying
    @Query(value = """
            insert into customer_order_line(order_id, menu_item_id, quantity)
            select :id, id, :quantity from menu_item where id = :menuId
            on conflict(order_id, menu_item_id)
            do update set quantity = customer_order_line.quantity + excluded.quantity
            where customer_order_line.quantity + excluded.quantity <= 99
            """, nativeQuery = true)
    int addLine(@Param("id") long id, @Param("menuId") long menuId, @Param("quantity") int quantity);

    @Modifying
    @Query(value = "update customer_order_line set quantity = :quantity where order_id = :id and id = :line",
            nativeQuery = true)
    int updateQuantity(@Param("id") long id, @Param("line") long line, @Param("quantity") int quantity);

    @Modifying
    @Query(value = "delete from customer_order_line where order_id = :id and id = :line", nativeQuery = true)
    int deleteLine(@Param("id") long id, @Param("line") long line);

    @Modifying
    @Query(value = "update customer_order_line set ready = true where order_id = :id and id = :line",
            nativeQuery = true)
    int markReady(@Param("id") long id, @Param("line") long line);

    @Query(value = "select exists(select 1 from customer_order_line where order_id = :id and not ready)",
            nativeQuery = true)
    boolean hasPendingLines(@Param("id") long id);

    @Modifying
    @Query(value = """
            update customer_order_line l set frozen_name = m.name, frozen_price = m.price
            from menu_item m where l.menu_item_id = m.id and l.order_id = :id
            """, nativeQuery = true)
    int freezeLines(@Param("id") long id);
}
