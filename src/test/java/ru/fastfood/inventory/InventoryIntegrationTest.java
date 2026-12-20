package ru.fastfood.inventory;

import static org.assertj.core.api.Assertions.*;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import ru.fastfood.Product;
import ru.fastfood.inventory.api.StockReceiving.ReceiptLine;
import ru.fastfood.inventory.service.Inventory;
import ru.fastfood.inventory.service.StockRejected;
import ru.fastfood.inventory.service.Stocktaking;

@SpringBootTest(properties = "fastfood.analytics.export-cron=-")
@AutoConfigureMockMvc
class InventoryIntegrationTest {
    private static final String SCHEMA = "fastfood_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 20);
    private static final ZoneId RESTAURANT_ZONE = ZoneId.of("Europe/Moscow");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.flyway.default-schema", () -> SCHEMA);
        registry.add("fastfood.cache.namespace", () -> SCHEMA);
        registry.add("spring.datasource.hikari.schema", () -> SCHEMA);
    }

    @Autowired JdbcTemplate db;
    @Autowired Inventory inventory;
    @Autowired Stocktaking stocktaking;
    @Autowired TransactionTemplate transaction;
    @Autowired MockMvc mvc;
    @MockitoBean Clock clock;

    @Autowired ru.fastfood.web.PageCache testPageCache;

    @BeforeEach
    void reset() {
        testPageCache.invalidate();
        db.execute("""
                truncate inventory_count_line, inventory_count, inventory_movement, inventory_batch,
                         inventory_critical_event, purchase_line, purchase
                """);
        db.update("update inventory_stock set version = 0, critical = false");
        when(clock.getZone()).thenReturn(RESTAURANT_ZONE);
        setToday(TODAY);
    }

    @AfterAll
    static void dropSchema(@Autowired JdbcTemplate db) {
        db.execute("drop schema " + SCHEMA + " cascade");
    }

    @Test
    void fefoUsesNearestExpiryFirstAndRejectsOverspendWithoutPartialWrites() throws Exception {
        long later = batch(1, "4", TODAY.plusDays(2), false);
        long earlier = batch(2, "3", TODAY.plusDays(1), false);

        mvc.perform(post("/inventory/POTATO/consume").param("quantity", "5"))
                .andExpect(redirectedUrl("/inventory")).andExpect(flash().attributeExists("notice"));
        assertQuantity(earlier, "0");
        assertQuantity(later, "2");
        assertMovement("CONSUMPTION", earlier, "-3");
        assertMovement("CONSUMPTION", later, "-2");

        mvc.perform(post("/inventory/POTATO/consume").param("quantity", "2.001"))
                .andExpect(redirectedUrl("/inventory")).andExpect(flash().attributeExists("error"));
        for (String invalid : List.of("0", "-1", "0.0001")) {
            assertThatThrownBy(() -> inventory.consume(Product.POTATO, new BigDecimal(invalid)))
                    .isInstanceOf(StockRejected.class);
        }
        assertQuantity(later, "2");
        assertThat(totalMovements("CONSUMPTION")).isEqualTo(2);
    }

    @Test
    void expiryTodayIsUsableAndBlockedOrExpiredStockIsExcluded() {
        long expired = batch(1, "3", TODAY.minusDays(1), false);
        long blocked = batch(2, "3", TODAY, true);
        long current = batch(3, "3", TODAY, false);

        inventory.consume(Product.POTATO, new BigDecimal("2"));
        assertQuantity(expired, "3");
        assertQuantity(blocked, "3");
        assertQuantity(current, "1");
        assertThat(totalMovements("CONSUMPTION")).isEqualTo(1);
    }

    @Test
    void fefoUsesBatchIdForEqualExpiryDates() {
        long first = batch(1, "3", TODAY, false);
        long second = batch(2, "3", TODAY, false);

        inventory.consume(Product.POTATO, BigDecimal.ONE);

        assertQuantity(first, "2");
        assertQuantity(second, "3");
    }

    @Test
    void concurrentConsumptionCannotSpendTheSameStockTwice() throws Exception {
        long batch = batch(1, "7", TODAY, false);
        var executor = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try {
            var first = executor.submit(() -> tryConsume(ready, start));
            var second = executor.submit(() -> tryConsume(ready, start));
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(List.of(first.get(5, TimeUnit.SECONDS), second.get(5, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
            assertQuantity(batch, "2");
            assertThat(totalMovements("CONSUMPTION")).isEqualTo(1);
        } finally {
            start.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void expiryBecomesUnavailableAtRestaurantMidnightAndIsWrittenOffOnlyOnce() throws Exception {
        long expiring = batch(1, "3", TODAY, false);
        long good = batch(2, "4", TODAY.plusDays(2), false);
        mvc.perform(get("/inventory")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Просроченных партий с остатком нет.")));
        assertThat(inventory.writeOffExpired()).isZero();

        when(clock.instant()).thenReturn(TODAY.plusDays(1).atStartOfDay(RESTAURANT_ZONE).toInstant().minusSeconds(1));
        assertThat(inventory.writeOffExpired()).isZero();
        setToday(TODAY.plusDays(1));
        assertThat(inventory.suggestedPurchase(Product.POTATO).orElseThrow()).isEqualByComparingTo("1");
        mvc.perform(get("/inventory")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Списать просрочку")));

        mvc.perform(post("/inventory/write-off")).andExpect(redirectedUrl("/inventory"));
        assertQuantity(expiring, "0");
        assertQuantity(good, "4");
        assertMovement("EXPIRY", expiring, "-3");
        assertThat(inventory.writeOffExpired()).isZero();
        assertThat(totalMovements("EXPIRY")).isEqualTo(1);
        assertThat(inventory.suggestedPurchase(Product.POTATO).orElseThrow()).isEqualByComparingTo("1");
    }

    @Test
    void countAndAdjustmentAreSeparateActionsAndCannotApplyTwice() throws Exception {
        long first = batch(1, "7", TODAY, false);
        long second = batch(2, "1", TODAY.plusDays(1), false);
        mvc.perform(get("/inventory/POTATO/count")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Зафиксировать подсчёт")));
        var response = mvc.perform(post("/inventory/POTATO/count").param("version", "0")
                        .param("actual-" + first, "6").param("actual-" + second, "0"))
                .andExpect(status().is3xxRedirection()).andReturn().getResponse();
        String countPage = response.getRedirectedUrl();
        assertThat(countPage).startsWith("/inventory/counts/");
        mvc.perform(get(countPage)).andExpect(status().isOk())
                .andExpect(content().string(containsString("-1.000")))
                .andExpect(content().string(containsString("Применить корректировку")));
        assertQuantity(first, "7");
        assertQuantity(second, "1");
        assertThat(totalMovements("ADJUSTMENT")).isZero();

        mvc.perform(post(countPage + "/apply")).andExpect(redirectedUrl(countPage));
        assertQuantity(first, "6");
        assertQuantity(second, "0");
        assertMovement("ADJUSTMENT", first, "-1");
        assertMovement("ADJUSTMENT", second, "-1");
        mvc.perform(post(countPage + "/apply")).andExpect(flash().attributeExists("error"));
        assertThat(totalMovements("ADJUSTMENT")).isEqualTo(2);
    }

    @Test
    void countIsStaleAfterConsumptionAndAfterNewReceipt() {
        long batch = batch(1, "7", TODAY, false);
        long beforeConsumption = stocktaking.record(Product.POTATO, 0, Map.of(batch, new BigDecimal("6")));
        inventory.consume(Product.POTATO, new BigDecimal("2"));
        assertThatThrownBy(() -> stocktaking.apply(beforeConsumption)).isInstanceOf(StockRejected.class)
                .hasMessageContaining("устарел");
        assertQuantity(batch, "5");

        long beforeReceipt = stocktaking.record(Product.POTATO, 1, Map.of(batch, new BigDecimal("6")));
        receive(2, "3", TODAY.plusDays(1));
        assertThatThrownBy(() -> stocktaking.apply(beforeReceipt)).isInstanceOf(StockRejected.class)
                .hasMessageContaining("устарел");
        assertQuantity(batch, "5");
        assertThat(totalMovements("ADJUSTMENT")).isZero();
    }

    @Test
    void countIsStaleWhenBatchExpiresWithoutStockMovement() {
        long batch = batch(1, "7", TODAY, false);
        long count = stocktaking.record(Product.POTATO, 0, Map.of(batch, new BigDecimal("6")));
        setToday(TODAY.plusDays(1));

        assertThatThrownBy(() -> stocktaking.apply(count)).isInstanceOf(StockRejected.class)
                .hasMessageContaining("устарел");
        assertQuantity(batch, "7");
        assertThat(totalMovements("ADJUSTMENT")).isZero();
    }

    @Test
    void countRequiresAllEligibleBatchesAndCurrentFormVersion() {
        long first = batch(1, "3", TODAY, false);
        long second = batch(2, "4", TODAY.plusDays(1), false);
        assertThatThrownBy(() -> stocktaking.record(Product.POTATO, 0, Map.of(first, BigDecimal.ZERO)))
                .isInstanceOf(StockRejected.class);
        assertThatThrownBy(() -> stocktaking.record(Product.POTATO, 0,
                Map.of(first, new BigDecimal("-1"), second, BigDecimal.ZERO))).isInstanceOf(StockRejected.class);
        inventory.consume(Product.POTATO, BigDecimal.ONE);
        assertThatThrownBy(() -> stocktaking.record(Product.POTATO, 0,
                Map.of(first, BigDecimal.ZERO, second, BigDecimal.ZERO))).isInstanceOf(StockRejected.class)
                .hasMessageContaining("Запас изменился");
        assertThat(db.queryForObject("select count(*) from inventory_count", Long.class)).isZero();
    }

    @Test
    void shortageIsStrictAndManagerChoosesWhetherAndHowMuchToPurchase() throws Exception {
        batch(1, "6", TODAY.plusDays(1), false);
        batch(2, "10", TODAY.minusDays(1), false);
        batch(3, "10", TODAY, true);
        inventory.consume(Product.POTATO, BigDecimal.ONE);
        assertThat(inventory.suggestedPurchase(Product.POTATO)).isEmpty();
        assertThat(criticalEvents()).isZero();

        inventory.consume(Product.POTATO, new BigDecimal("2"));
        mvc.perform(get("/inventory")).andExpect(status().isOk())
                .andExpect(content().string(containsString("/purchasing/replenish?product=POTATO")));
        mvc.perform(get("/purchasing/replenish").param("product", "POTATO")).andExpect(status().isOk())
                .andExpect(content().string(containsString("value=\"2.000\"")));
        assertThat(db.queryForObject("select count(*) from purchase", Long.class)).isZero();
        assertThat(criticalEvents()).isEqualTo(1);

        mvc.perform(post("/purchasing/replenish").param("product", "POTATO")
                        .param("supplier", "Основной поставщик").param("quantity", "0"))
                .andExpect(redirectedUrl("/purchasing/replenish?product=POTATO"));
        assertThat(db.queryForObject("select count(*) from purchase", Long.class)).isZero();

        var response = mvc.perform(post("/purchasing/replenish").param("product", "POTATO")
                        .param("supplier", "Основной поставщик").param("quantity", "4"))
                .andExpect(status().is3xxRedirection()).andReturn().getResponse();
        mvc.perform(get(response.getRedirectedUrl())).andExpect(status().isOk())
                .andExpect(content().string(containsString("Черновик")));
        assertThat(db.queryForObject("select status from purchase", String.class)).isEqualTo("DRAFT");
        assertThat(db.queryForObject("select quantity from purchase_line", BigDecimal.class))
                .isEqualByComparingTo("4");

        receive(4, "4", TODAY.plusDays(2));
        mvc.perform(get("/inventory")).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("/purchasing/replenish?product=POTATO"))));
        mvc.perform(get("/purchasing/replenish").param("product", "POTATO"))
                .andExpect(redirectedUrl("/inventory"));
        assertThat(criticalEvents()).isEqualTo(1);

        inventory.consume(Product.POTATO, new BigDecimal("3"));
        assertThat(criticalEvents()).isEqualTo(2);
    }

    private boolean tryConsume(CountDownLatch ready, CountDownLatch start) throws InterruptedException {
        ready.countDown();
        if (!start.await(5, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Запросы не стартовали одновременно");
        }
        try {
            inventory.consume(Product.POTATO, new BigDecimal("5"));
            return true;
        } catch (StockRejected rejected) {
            return false;
        }
    }

    private void setToday(LocalDate date) {
        when(clock.instant()).thenReturn(date.atStartOfDay(RESTAURANT_ZONE).toInstant());
    }

    private long batch(long source, String quantity, LocalDate expires, boolean blocked) {
        return db.queryForObject("""
                insert into inventory_batch(source_line_id, product_code, quantity, expires_on, blocked)
                values (?, 'POTATO', ?, ?, ?) returning id
                """, Long.class, source, new BigDecimal(quantity), expires, blocked);
    }

    private void receive(long source, String quantity, LocalDate expires) {
        transaction.executeWithoutResult(status ->
                inventory.receive(List.of(new ReceiptLine(source, Product.POTATO, new BigDecimal(quantity), expires))));
        testPageCache.invalidate();
    }

    private long totalMovements(String kind) {
        return db.queryForObject("select count(*) from inventory_movement where kind = ?", Long.class, kind);
    }

    private void assertQuantity(long batch, String quantity) {
        assertThat(db.queryForObject("select quantity from inventory_batch where id = ?", BigDecimal.class, batch))
                .isEqualByComparingTo(quantity);
    }

    private void assertMovement(String kind, long batch, String delta) {
        assertThat(db.queryForObject("select quantity from inventory_movement where batch_id = ? and kind = ?",
                BigDecimal.class, batch, kind)).isEqualByComparingTo(delta);
    }

    private long criticalEvents() {
        return db.queryForObject("select count(*) from inventory_critical_event where product_code = 'POTATO'", Long.class);
    }
}
