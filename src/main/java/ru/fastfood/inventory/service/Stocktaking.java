package ru.fastfood.inventory.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.fastfood.Product;
import ru.fastfood.inventory.dto.StockCountFormDto;
import ru.fastfood.inventory.repository.StocktakingRepository;
import ru.fastfood.inventory.model.StockData.Count;
import ru.fastfood.inventory.model.StockData.CountLine;
import ru.fastfood.inventory.model.StockCountEntity;
import ru.fastfood.inventory.model.StockData.Batch;
import ru.fastfood.inventory.model.StockData.MovementKind;

@Service
public class Stocktaking {
    private final Inventory inventory;
    private final StocktakingRepository repository;

    Stocktaking(Inventory inventory, StocktakingRepository repository) {
        this.inventory = inventory;
        this.repository = repository;
    }

    @Transactional
    public StockCountFormDto form(Product product) {
        // версию запаса отдаём вместе с формой, чтобы заметить изменения после открытия
        long version = inventory.lock(product);
        return new StockCountFormDto(version, inventory.usableBatches(product, inventory.today()));
    }

    @Transactional
    public long record(Product product, long expectedVersion, Map<Long, BigDecimal> actual) {
        long version = inventory.lock(product);
        if (version != expectedVersion) {
            throw new StockRejected("Запас изменился. Откройте свежую форму и повторите подсчёт.");
        }
        List<Batch> batches = inventory.usableBatches(product, inventory.today());
        if (batches.isEmpty() || batches.size() != actual.size()
                || batches.stream().anyMatch(batch -> !actual.containsKey(batch.id()))) {
            throw new StockRejected("Проверьте фактический остаток каждой пригодной партии.");
        }
        actual.values().forEach(Inventory::validateQuantity);

        // сохраняем и учётное количество, и сколько насчитали на складе
        long id = repository.save(new StockCountEntity(product, version)).getId();
        for (Batch batch : batches) {
            repository.addLine(id, batch.id(), batch.quantity(), actual.get(batch.id()));
        }
        return id;
    }

    public Count get(long id) {
        return repository.find(id).orElseThrow(() -> new StockRejected("Подсчёт не найден."));
    }

    public List<Count> recentCounts() {
        return repository.recentCounts();
    }

    public List<CountLine> lines(long id) {
        return repository.lines(id);
    }

    @Transactional
    public void apply(long id) {
        Product product = get(id).product();
        long currentVersion = inventory.lock(product);
        // перечитываем подсчёт под блокировкой, другой запрос мог уже его применить
        Count count = get(id);
        if (count.applied()) {
            throw new StockRejected("Этот подсчёт уже применён.");
        }
        LocalDate date = inventory.today();
        List<Batch> batches = inventory.usableBatches(product, date);
        List<CountLine> lines = lines(id);
        Map<Long, Batch> byId = new HashMap<>();
        batches.forEach(batch -> byId.put(batch.id(), batch));
        // версия ловит движения по складу, сверка партий ловит просрочку без движений
        if (count.version() != currentVersion || byId.size() != lines.size()
                || lines.stream().anyMatch(line -> !byId.containsKey(line.batchId()))) {
            throw new StockRejected("Подсчёт устарел. Зафиксируйте фактический остаток заново.");
        }

        for (CountLine line : lines) {
            inventory.setQuantity(byId.get(line.batchId()), line.actual(), MovementKind.ADJUSTMENT);
        }
        if (lines.stream().anyMatch(line -> line.difference().signum() != 0)) {
            inventory.stockChanged(product, date);
        }
        repository.markApplied(id);
    }
}
