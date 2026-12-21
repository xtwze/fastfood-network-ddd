package ru.fastfood.analytics;

import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import ru.fastfood.orders.api.CompletedOrders;

@Component
class CompletedOrdersExport {
    private static final Logger LOG = LoggerFactory.getLogger(CompletedOrdersExport.class);

    private final CompletedOrders orders;
    private final ClickHouseReport clickHouse;


    CompletedOrdersExport(CompletedOrders orders, ClickHouseReport clickHouse) {
        this.orders = orders;
        this.clickHouse = clickHouse;
    }

    @Scheduled(cron = "${fastfood.analytics.export-cron:*/5 * * * * *}")
    void export() {
        var entries = orders.pending();
        if (entries.isEmpty()) {
            return;
        }

        try {
            clickHouse.append(entries);
            // только после ответа ClickHouse отмечаем записи, иначе попробуем снова
            entries.forEach(entry -> orders.markExported(entry.orderId()));
        } catch (IOException error) {
            LOG.warn("Выгрузка будет повторена: {}", error.getClass().getSimpleName());
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        }
    }
}
