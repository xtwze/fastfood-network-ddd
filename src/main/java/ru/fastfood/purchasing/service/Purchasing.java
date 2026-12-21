package ru.fastfood.purchasing.service;

import static ru.fastfood.purchasing.model.PurchaseStatus.*;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ru.fastfood.Product;
import ru.fastfood.inventory.api.StockReceiving.ReceiptLine;
import ru.fastfood.inventory.api.StockReceiving;
import ru.fastfood.purchasing.api.SupplierPort;
import ru.fastfood.purchasing.dto.PurchaseDto;
import ru.fastfood.purchasing.dto.PurchaseLineDto;
import ru.fastfood.purchasing.model.PurchaseEntity;
import ru.fastfood.purchasing.model.PurchaseStatus;
import ru.fastfood.purchasing.repository.PurchaseRepository;

@Service
public class Purchasing {
    public static final List<String> SUPPLIERS = List.of("Основной поставщик", "Резервный поставщик");

    private final PurchaseRepository repository;
    private final SupplierPort supplierPort;
    private final StockReceiving stock;
    private final Clock clock;

    Purchasing(PurchaseRepository repository, SupplierPort supplierPort, StockReceiving stock, Clock clock) {
        this.repository = repository;
        this.supplierPort = supplierPort;
        this.stock = stock;
        this.clock = clock;
    }

    public List<PurchaseDto> all() {
        return repository.findAllPurchases();
    }

    public PurchaseDto get(long id) {
        return find(id, false);
    }

    public List<PurchaseLineDto> lines(long id) {
        return repository.findLines(id);
    }

    public long create(String supplier) {
        if (!SUPPLIERS.contains(supplier)) {
            throw new PurchaseRejected("Выберите поставщика из списка.");
        }
        return repository.save(new PurchaseEntity(supplier, DRAFT)).getId();
    }

    @Transactional
    public long createWithLine(String supplier, Product product, BigDecimal quantity) {
        long id = create(supplier);
        addLine(id, product, quantity);
        return id;
    }

    @Transactional
    public void addLine(long id, Product product, BigDecimal quantity) {
        require(id, DRAFT);
        if (quantity.signum() <= 0 || quantity.scale() > 3
                || quantity.compareTo(new BigDecimal("999999999.999")) > 0) {
            throw new PurchaseRejected("Введите положительное количество с точностью до 0,001 кг.");
        }
        repository.insertLine(id, product.name(), quantity);
    }

    @Transactional
    public void removeLine(long id, long lineId) {
        require(id, DRAFT);
        repository.deleteLine(id, lineId);
    }

    @Transactional
    public void send(long id) {
        require(id, DRAFT);
        if (lines(id).isEmpty()) {
            throw new PurchaseRejected("Добавьте хотя бы одну позицию.");
        }
        repository.setStatus(id, SENT);
    }

    @Transactional
    public void checkReply(long id) {
        // поставщика можно подменить в тесте, переходы статусов остаются здесь
        PurchaseDto purchase = require(id, SENT);
        PurchaseStatus status = switch (supplierPort.replyTo(id, purchase.supplier())) {
            case CONFIRMED -> CONFIRMED;
            case REFUSED -> REFUSED;
        };
        repository.setStatus(id, status);
    }

    @Transactional
    public void ship(long id) {
        require(id, CONFIRMED);
        repository.setStatus(id, SHIPPED);
    }

    @Transactional
    public void arrive(long id) {
        require(id, SHIPPED);
        repository.setStatus(id, ARRIVED);
    }

    // срок годности записываем отдельно для каждой строки поставки
    @Transactional
    public void passInspection(long id, Map<Long, LocalDate> dates) {
        require(id, ARRIVED);
        LocalDate today = LocalDate.now(clock);
        for (PurchaseLineDto line : lines(id)) {
            LocalDate date = dates.get(line.id());
            if (date == null || date.isBefore(today)) {
                throw new PurchaseRejected("Укажите действующий срок годности для каждой партии.");
            }
            repository.setExpiry(line.id(), date);
        }
        repository.setStatus(id, PASSED);
    }

    @Transactional
    public void failInspection(long id) {
        require(id, ARRIVED);
        repository.setStatus(id, FAILED);
    }

    @Transactional
    public void accept(long id) {
        // блокировка закупки держится до конца транзакции, второй запрос дождётся первого
        require(id, PASSED);
        List<ReceiptLine> receipt = lines(id).stream()
                .map(line -> new ReceiptLine(line.id(), line.product(), line.quantity(), line.expiresOn()))
                .toList();
        repository.setStatus(id, ACCEPTED);
        // если склад не запишет хотя бы одну партию, статус приёмки тоже откатится
        stock.receive(receipt);
    }

    @Transactional
    public void startReturn(long id) {
        require(id, FAILED);
        repository.setStatus(id, RETURN_PENDING);
    }

    @Transactional
    public void finishReturn(long id) {
        require(id, RETURN_PENDING);
        repository.setStatus(id, RETURNED);
    }

    private PurchaseDto require(long id, PurchaseStatus expected) {
        PurchaseDto purchase = find(id, true);
        if (purchase.status() != expected) {
            throw new PurchaseRejected("Действие недоступно для статуса «" + purchase.status().label() + "».");
        }
        return purchase;
    }

    private PurchaseDto find(long id, boolean lock) {
        if (lock) {
            repository.lock(id);
        }
        return repository.findPurchase(id)
                .orElseThrow(() -> new PurchaseRejected("Закупка не найдена."));
    }

}
