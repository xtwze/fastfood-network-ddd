package ru.fastfood.purchasing;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import ru.fastfood.Product;

@SpringBootTest(properties = "fastfood.analytics.export-cron=-")
@AutoConfigureMockMvc
class PurchasingIntegrationTest {
    private static final String SCHEMA = "fastfood_test_" + UUID.randomUUID().toString().replace("-", "");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.flyway.default-schema", () -> SCHEMA);
        registry.add("fastfood.cache.namespace", () -> SCHEMA);
        registry.add("spring.datasource.hikari.schema", () -> SCHEMA);
    }

    @Autowired Purchasing purchasing;
    @Autowired JdbcTemplate db;
    @Autowired Clock clock;
    @Autowired MockMvc mvc;
    @Autowired StringRedisTemplate redis;
    @MockitoSpyBean SupplierPort supplier;

    @Autowired ru.fastfood.web.PageCache testPageCache;

    @BeforeEach
    void reset() {
        testPageCache.invalidate();
        db.execute("truncate inventory_count_line, inventory_count, inventory_movement, inventory_batch, purchase_line, purchase");
    }

    @AfterAll
    static void dropSchema(@Autowired JdbcTemplate db) {
        db.execute("drop schema " + SCHEMA + " cascade");
    }

    @Test
    void listUsesRedisAndRefreshesAfterFormSubmission() throws Exception {
        mvc.perform(get("/purchasing")).andExpect(status().isOk())
                .andExpect(content().string(containsText("Закупок пока нет.")));
        String prefix = "fastfood:" + SCHEMA + ":html:v1:";
        String generation = redis.opsForValue().get(prefix + "generation");
        String pageKey = prefix + generation + ":/purchasing:" + LocalDate.now(clock);
        assertThat(redis.opsForValue().get(pageKey)).contains("Закупок пока нет.");
        assertThat(redis.getExpire(pageKey)).isPositive();

        purchasing.create("Основной поставщик");
        mvc.perform(get("/purchasing")).andExpect(content().string(containsText("Закупок пока нет.")));
        mvc.perform(get("/purchasing").session(new MockHttpSession()))
                .andExpect(content().string(containsText("Черновик")));

        mvc.perform(post("/purchasing").param("supplier", "Резервный поставщик"))
                .andExpect(status().is3xxRedirection());
        assertThat(redis.opsForValue().get(prefix + "generation")).isNotEqualTo(generation);
        mvc.perform(get("/purchasing")).andExpect(content().string(containsText("Черновик")));
    }

    @Test
    void browserFlowAndRepeatedAcceptance() throws Exception {
        mvc.perform(get("/purchasing")).andExpect(status().isOk());
        mvc.perform(post("/purchasing").param("supplier", "Основной поставщик"))
                .andExpect(status().is3xxRedirection());
        long id = purchasing.all().get(0).id();
        mvc.perform(get(path(id, ""))).andExpect(status().isOk())
                .andExpect(content().string(containsText("Черновик")));
        for (String kg : new String[]{"3", "4"}) {
            mvc.perform(post(path(id, "/add-line")).param("product", "POTATO").param("quantity", kg))
                    .andExpect(status().is3xxRedirection());
        }
        for (String action : new String[]{"send", "reply", "ship", "arrive"}) {
            mvc.perform(post(path(id, "/" + action))).andExpect(status().is3xxRedirection());
        }
        var inspection = post(path(id, "/pass"));
        var lines = purchasing.lines(id);
        inspection.param("expires-" + lines.get(0).id(), LocalDate.now(clock).plusDays(1).toString())
                .param("expires-" + lines.get(1).id(), LocalDate.now(clock).plusDays(2).toString());
        mvc.perform(inspection).andExpect(status().is3xxRedirection());
        mvc.perform(post(path(id, "/accept"))).andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeCount(0));
        mvc.perform(get(path(id, ""))).andExpect(status().isOk())
                .andExpect(content().string(containsText("Принята")));
        mvc.perform(post(path(id, "/accept"))).andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("error"));
        mvc.perform(get("/inventory")).andExpect(status().isOk())
                .andExpect(content().string(containsText("7.000")));
        assertReceipt(id);
    }

    @Test
    void substitutedSupplierCanRefuseAndBlocksShipping() {
        long id = draft();
        purchasing.send(id);
        doReturn(SupplierPort.Reply.REFUSED).when(supplier).replyTo(id, "Основной поставщик");

        purchasing.checkReply(id);

        assertThat(purchasing.get(id).status()).isEqualTo(PurchaseStatus.REFUSED);
        assertThatThrownBy(() -> purchasing.ship(id)).isInstanceOf(PurchaseRejected.class);
        assertEmptyStock();
    }

    @Test
    void rejectsEmptyDraftAndArrivalWithoutShipping() {
        long id = purchasing.create("Основной поставщик");
        assertThatThrownBy(() -> purchasing.send(id)).isInstanceOf(PurchaseRejected.class);
        assertThatThrownBy(() -> purchasing.arrive(id)).isInstanceOf(PurchaseRejected.class);
        assertThat(purchasing.get(id).status()).isEqualTo(PurchaseStatus.DRAFT);
    }

    @Test
    void rejectedDeliveryReturnsWithoutStockAndCannotBeAccepted() {
        long id = arrived();
        assertThatThrownBy(() -> purchasing.accept(id)).isInstanceOf(PurchaseRejected.class);
        assertThatThrownBy(() -> purchasing.passInspection(id, Map.of())).isInstanceOf(PurchaseRejected.class);
        purchasing.failInspection(id);
        assertThatThrownBy(() -> purchasing.accept(id)).isInstanceOf(PurchaseRejected.class);
        purchasing.startReturn(id);
        purchasing.finishReturn(id);
        assertThat(purchasing.get(id).status()).isEqualTo(PurchaseStatus.RETURNED);
        assertEmptyStock();
    }

    @Test
    void rollsBackStatusAndFirstReceiptWhenSecondMovementFails() {
        long id = inspected();
        db.execute("alter table inventory_movement add constraint demo_failure check (quantity <> 4)");
        try {
            assertThatThrownBy(() -> purchasing.accept(id)).isInstanceOf(DataIntegrityViolationException.class);
            assertThat(purchasing.get(id).status()).isEqualTo(PurchaseStatus.PASSED);
            assertEmptyStock();
        } finally {
            db.execute("alter table inventory_movement drop constraint demo_failure");
        }

        purchasing.accept(id);
        assertReceipt(id);
    }

    @Test
    void concurrentRequestsPostStockOnlyOnce() throws Exception {
        long id = inspected();
        var pool = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try {
            var first = pool.submit(() -> tryAccept(id, ready, start));
            var second = pool.submit(() -> tryAccept(id, ready, start));
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(java.util.List.of(first.get(5, TimeUnit.SECONDS), second.get(5, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
            assertReceipt(id);
        } finally {
            start.countDown();
            pool.shutdownNow();
        }
    }

    private boolean tryAccept(long id, CountDownLatch ready, CountDownLatch start) throws InterruptedException {
        ready.countDown();
        if (!start.await(5, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Запросы не стартовали одновременно");
        }
        try {
            purchasing.accept(id);
            return true;
        } catch (PurchaseRejected rejected) {
            return false;
        }
    }

    private long draft() {
        long id = purchasing.create("Основной поставщик");
        purchasing.addLine(id, Product.POTATO, new BigDecimal("3"));
        purchasing.addLine(id, Product.POTATO, new BigDecimal("4"));
        return id;
    }

    private long arrived() {
        long id = draft();
        purchasing.send(id);
        purchasing.checkReply(id);
        purchasing.ship(id);
        purchasing.arrive(id);
        return id;
    }

    private long inspected() {
        long id = arrived();
        LocalDate today = LocalDate.now(clock);
        var lines = purchasing.lines(id);
        purchasing.passInspection(id, Map.of(lines.get(0).id(), today.plusDays(1),
                lines.get(1).id(), today.plusDays(2)));
        return id;
    }

    private void assertReceipt(long id) {
        assertThat(purchasing.get(id).status()).isEqualTo(PurchaseStatus.ACCEPTED);
        assertThat(db.queryForObject("select count(*) from inventory_batch", Long.class)).isEqualTo(2);
        assertThat(db.queryForObject("select sum(quantity) from inventory_batch", BigDecimal.class))
                .isEqualByComparingTo("7");
        assertThat(db.queryForObject("select count(*) from inventory_movement", Long.class)).isEqualTo(2);
        var quantities = db.queryForList("select quantity from inventory_movement order by batch_id",
                BigDecimal.class).stream().map(BigDecimal::stripTrailingZeros).collect(Collectors.toList());
        assertThat(quantities).containsExactly(new BigDecimal("3"), new BigDecimal("4"));
    }

    private void assertEmptyStock() {
        assertThat(db.queryForObject("select count(*) from inventory_batch", Long.class)).isZero();
        assertThat(db.queryForObject("select count(*) from inventory_movement", Long.class)).isZero();
    }

    private static String path(long id, String action) {
        return "/purchasing/" + id + action;
    }

    private static org.hamcrest.Matcher<String> containsText(String value) {
        return org.hamcrest.Matchers.containsString(value);
    }
}
