package ru.fastfood.inventory.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ru.fastfood.Product;
import ru.fastfood.inventory.dto.InventoryOverviewDto;
import ru.fastfood.inventory.repository.InventoryRepository;
import ru.fastfood.inventory.model.InventoryBatchEntity;
import ru.fastfood.inventory.model.StockData.Batch;
import ru.fastfood.inventory.model.StockData.MovementKind;
import ru.fastfood.inventory.model.StockData.Movement;
import ru.fastfood.inventory.model.StockData.Balance;
import ru.fastfood.inventory.api.StockReceiving;
import ru.fastfood.inventory.api.StockShortage;

@Service
public class Inventory implements StockReceiving, StockShortage {
    private static final BigDecimal MAX_QUANTITY = new BigDecimal("999999999.999");
    private final InventoryRepository repository;
    private final Clock clock;

    Inventory(InventoryRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void receive(List<ReceiptLine> lines) {
        // блокируем продукты в одном порядке, чтобы параллельные операции не ждали друг друга по кругу
        List<Product> products = lines.stream().map(ReceiptLine::product).distinct().sorted().toList();
        products.forEach(this::lock);
        LocalDate date = today();
        for (ReceiptLine line : lines) {
            long batchId = repository.save(new InventoryBatchEntity(line.sourceLineId(), line.product(),
                    line.quantity(), line.expiresOn())).getId();
            repository.recordMovement(batchId, MovementKind.RECEIPT.name(), line.quantity());
        }
        products.forEach(product -> stockChanged(product, date));
    }

    @Transactional
    public void consume(Product product, BigDecimal quantity) {
        validateQuantity(quantity);
        if (quantity.signum() == 0) {
            throw new StockRejected("Расход должен быть больше нуля.");
        }

        lock(product);
        LocalDate date = today();
        // партии уже отсортированы по сроку и ID, поэтому берём их по порядку
        List<Batch> available = usableBatches(product, date).stream()
                .filter(batch -> batch.quantity().signum() > 0).toList();
        BigDecimal total = available.stream().map(Batch::quantity).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (total.compareTo(quantity) < 0) {
            throw new StockRejected("Недостаточно пригодного запаса.");
        }

        BigDecimal remaining = quantity;
        for (Batch batch : available) {
            BigDecimal consumed = batch.quantity().min(remaining);
            setQuantity(batch, batch.quantity().subtract(consumed), MovementKind.CONSUMPTION);
            remaining = remaining.subtract(consumed);
            if (remaining.signum() == 0) {
                break;
            }
        }
        stockChanged(product, date);
    }

    @Transactional
    public int writeOffExpired() {
        for (Product product : Product.values()) {
            lock(product);
        }
        LocalDate date = today();
        // срок включительный, партии со сроком сегодня ещё не списываем
        List<Batch> expired = repository.expiredBatches(date);
        expired.forEach(batch -> setQuantity(batch, BigDecimal.ZERO, MovementKind.EXPIRY));
        expired.stream().map(Batch::product).distinct().forEach(product -> stockChanged(product, date));
        return expired.size();
    }

    @Transactional
    public InventoryOverviewDto overview() {
        for (Product product : Product.values()) {
            lock(product);
        }
        LocalDate date = today();
        List<Balance> balances = Arrays.stream(Product.values())
                .map(product -> refreshCritical(product, date)).toList();
        List<Batch> batches = repository.allBatches();
        List<Movement> movements = repository.movements();
        return new InventoryOverviewDto(date, balances, batches, movements);
    }

    @Override
    @Transactional
    public Optional<BigDecimal> suggestedPurchase(Product product) {
        lock(product);
        Balance balance = refreshCritical(product, today());
        return balance.critical() ? Optional.of(balance.suggestedQuantity()) : Optional.empty();
    }

    List<Batch> usableBatches(Product product, LocalDate date) {
        return repository.usableBatches(product, date);
    }

    long lock(Product product) {
        return repository.lock(product.name());
    }

    void setQuantity(Batch batch, BigDecimal quantity, MovementKind kind) {
        BigDecimal delta = quantity.subtract(batch.quantity());
        if (delta.signum() != 0) {
            repository.updateQuantity(batch.id(), quantity);
            repository.recordMovement(batch.id(), kind.name(), delta);
        }
    }

    void stockChanged(Product product, LocalDate date) {
        repository.incrementVersion(product.name());
        refreshCritical(product, date);
    }

    LocalDate today() {
        return LocalDate.now(clock);
    }

    static void validateQuantity(BigDecimal quantity) {
        if (quantity.signum() < 0 || quantity.scale() > 3 || quantity.compareTo(MAX_QUANTITY) > 0) {
            throw new StockRejected("Введите количество от 0 до 999999999,999 кг с точностью до 0,001 кг.");
        }
    }

    private Balance refreshCritical(Product product, LocalDate date) {
        Balance stored = repository.balance(product, date);

        // событие пишем при переходе ниже порога, пока дефицит держится — без повторов
        boolean critical = stored.usable().compareTo(stored.threshold()) < 0;
        if (critical != stored.critical()) {
            repository.updateCritical(product.name(), critical);
            if (critical) {
                repository.recordCritical(product.name(), stored.usable(), stored.threshold());
            }
        }
        return new Balance(product, stored.usable(), stored.threshold(), stored.version(), critical);
    }

}
