package ru.fastfood.orders.service;

import static ru.fastfood.orders.model.OrderStatus.*;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ru.fastfood.orders.dto.MenuItemDto;
import ru.fastfood.orders.dto.OrderDto;
import ru.fastfood.orders.dto.OrderLineDto;
import ru.fastfood.orders.model.CustomerOrder;
import ru.fastfood.orders.model.OrderStatus;
import ru.fastfood.orders.repository.OrderOutbox;
import ru.fastfood.orders.repository.OrderRepository;

@Service
public class Orders {
    private final OrderRepository repository;
    private final OrderOutbox outbox;
    private final Clock clock;

    Orders(OrderRepository repository, OrderOutbox outbox, Clock clock) {
        this.repository = repository;
        this.outbox = outbox;
        this.clock = clock;
    }

    public long create() {
        return repository.save(new CustomerOrder()).getId();
    }

    public List<OrderDto> all() {
        return repository.findAllByOrderByIdDesc().stream().map(Orders::toDto).toList();
    }

    public OrderDto get(long id) {
        return repository.findById(id).map(Orders::toDto)
                .orElseThrow(() -> new OrderRejected("Заказ не найден."));
    }

    public List<MenuItemDto> menu() {
        return repository.findMenu();
    }

    public List<OrderLineDto> lines(long id) {
        return repository.findLines(id);
    }

    @Transactional
    public void add(long id, long menuId, int quantity) {
        require(id, DRAFT);
        validateQuantity(quantity);
        int inserted = repository.addLine(id, menuId, quantity);
        if (inserted == 0) {
            throw new OrderRejected("Проверьте блюдо и количество. Максимум — 99 порций одной позиции.");
        }
    }

    @Transactional
    public void changeQuantity(long id, long line, int quantity) {
        require(id, DRAFT);
        validateQuantity(quantity);
        requireLine(repository.updateQuantity(id, line, quantity));
    }

    @Transactional
    public void remove(long id, long line) {
        require(id, DRAFT);
        requireLine(repository.deleteLine(id, line));
    }

    @Transactional
    public void place(long id) {
        CustomerOrder order = require(id, DRAFT);
        // после передачи на кухню изменение меню уже не меняет название и цену в заказе
        if (repository.freezeLines(id) == 0) {
            throw new OrderRejected("Добавьте хотя бы одну позицию.");
        }
        order.changeStatus(PLACED);
    }

    @Transactional
    public void start(long id) {
        require(id, PLACED).changeStatus(COOKING);
    }

    // готовность отмечаем по позициям, заказ станет готовым после последней
    @Transactional
    public void ready(long id, long line) {
        CustomerOrder order = require(id, COOKING);
        requireLine(repository.markReady(id, line));
        boolean hasPending = repository.hasPendingLines(id);
        if (!hasPending) {
            order.changeStatus(READY);
        }
    }

    @Transactional
    public void issue(long id) {
        CustomerOrder order = require(id, READY);
        Instant now = clock.instant();
        order.issue(now);
        // выдачу и факт для отчёта сохраняем вместе, чтобы очередь пережила перезапуск
        outbox.enqueue(id, now, total(lines(id)));
    }

    @Transactional
    public void cancel(long id) {
        CustomerOrder order = findForUpdate(id);
        OrderStatus status = order.getStatus();
        if (!status.canCancel()) {
            throw new OrderRejected("Отмена доступна только до начала приготовления.");
        }
        if (status == DRAFT) {
            repository.freezeLines(id);
        }
        order.changeStatus(CANCELED);
    }

    public static BigDecimal total(List<OrderLineDto> lines) {
        return lines.stream().map(OrderLineDto::subtotal).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private CustomerOrder findForUpdate(long id) {
        return repository.findForUpdate(id)
                .orElseThrow(() -> new OrderRejected("Заказ не найден."));
    }

    private static OrderDto toDto(CustomerOrder order) {
        return new OrderDto(order.getId(), order.getStatus());
    }

    private CustomerOrder require(long id, OrderStatus expected) {
        CustomerOrder order = findForUpdate(id);
        if (order.getStatus() != expected) {
            throw new OrderRejected("Действие недоступно для статуса «" + order.getStatus().label() + "».");
        }
        return order;
    }

    private void validateQuantity(int quantity) {
        if (quantity < 1 || quantity > 99) {
            throw new OrderRejected("Количество должно быть от 1 до 99.");
        }
    }

    private void requireLine(int changed) {
        if (changed == 0) {
            throw new OrderRejected("Позиция не найдена в этом заказе.");
        }
    }
}
