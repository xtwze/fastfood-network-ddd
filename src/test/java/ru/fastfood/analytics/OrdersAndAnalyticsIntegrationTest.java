package ru.fastfood.analytics;

import static org.assertj.core.api.Assertions.*;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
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

import ru.fastfood.analytics.dto.CompletedOrdersStatsDto;
import ru.fastfood.analytics.repository.ClickHouseReportRepository;
import ru.fastfood.analytics.service.CompletedOrdersExport;
import ru.fastfood.orders.api.CompletedOrders;

@SpringBootTest(properties = "fastfood.analytics.export-cron=-")
@AutoConfigureMockMvc
class OrdersAndAnalyticsIntegrationTest {
    private static final String SCHEMA = "fastfood_test_" + UUID.randomUUID().toString().replace("-", "");
    private static final ZoneId RESTAURANT_ZONE = ZoneId.of("Europe/Moscow");
    private static final LocalDate DATE = LocalDate.of(2026, 12, 20);
    private static final Instant START = DATE.atStartOfDay(RESTAURANT_ZONE).toInstant();
    private static final Instant END = DATE.plusDays(1).atStartOfDay(RESTAURANT_ZONE).toInstant();
    private static final String URL = env("FASTFOOD_CLICKHOUSE_URL", "http://127.0.0.1:58123");
    private static final String USER = env("FASTFOOD_CLICKHOUSE_USER", "fastfood");
    private static final String PASSWORD = env("FASTFOOD_CLICKHOUSE_PASSWORD", "local-fastfood");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.flyway.default-schema", () -> SCHEMA);
        registry.add("spring.datasource.hikari.schema", () -> SCHEMA);
        registry.add("fastfood.analytics.database", () -> SCHEMA);
    }

    @Autowired JdbcTemplate db;
    @Autowired MockMvc mvc;
    @Autowired CompletedOrders queue;
    @Autowired ClickHouseReportRepository report;
    @Autowired CompletedOrdersExport exporter;
    @MockitoBean Clock clock;

    @BeforeAll
    static void createAnalyticsDatabase() throws Exception {
        clickHouse("create database " + SCHEMA);
    }

    @BeforeEach
    void reset() throws Exception {
        db.execute("truncate completed_order_outbox, customer_order_line, customer_order");
        db.update("update menu_item set name = 'Чизбургер', price = 249 where id = 1");
        clickHouse("drop table if exists " + SCHEMA + ".completed_order sync");
        when(clock.getZone()).thenReturn(RESTAURANT_ZONE);
        when(clock.instant()).thenReturn(START);
    }

    @AfterAll
    static void cleanup(@Autowired JdbcTemplate db) throws Exception {
        db.execute("drop schema " + SCHEMA + " cascade");
        clickHouse("drop database if exists " + SCHEMA + " sync");
    }

    @Test
    void draftEditingAndKitchenFlowFreezeMenuAndRequireAllPositions() throws Exception {
        long id = create();
        mvc.perform(get(path(id))).andExpect(status().isOk())
                .andExpect(content().string(containsString("Черновик")));
        rejected(id, "place");
        add(id, 1, 1);
        long first = line(id, 1);
        mvc.perform(post(path(id) + "/quantity").param("lineId", Long.toString(first)).param("quantity", "2"))
                .andExpect(flash().attributeCount(0));
        add(id, 2, 1);
        long removed = line(id, 2);
        mvc.perform(post(path(id) + "/remove").param("lineId", Long.toString(removed)))
                .andExpect(flash().attributeCount(0));
        assertThat(db.queryForObject("select count(*) from customer_order_line where order_id = ?", Long.class, id))
                .isEqualTo(1);
        add(id, 2, 1);
        long second = line(id, 2);

        action(id, "place");
        db.update("update menu_item set name = 'Новое название', price = 300 where id = 1");
        mvc.perform(get("/orders")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Чизбургер × 2")));
        mvc.perform(get(path(id))).andExpect(status().isOk())
                .andExpect(content().string(containsString("607.00")))
                .andExpect(content().string(not(containsString("Новое название"))));
        rejected(id, "place");
        mvc.perform(post(path(id) + "/quantity").param("lineId", Long.toString(first)).param("quantity", "3"))
                .andExpect(flash().attributeExists("error"));
        action(id, "start");
        ready(id, first);
        assertStatus(id, "COOKING");
        rejected(id, "issue");
        ready(id, second);
        action(id, "issue");
        rejected(id, "issue");
        assertStatus(id, "ISSUED");
        assertThat(queue.pending()).singleElement().satisfies(entry -> {
            assertThat(entry.orderId()).isEqualTo(id);
            assertThat(entry.total()).isEqualByComparingTo("607.00");
        });
        mvc.perform(get("/orders")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Выдан")))
                .andExpect(content().string(containsString("Активных заказов нет.")));
    }

    @Test
    void cancellationAllowedBeforeCookingAndExcludedFromReport() throws Exception {
        long draft = create();
        action(draft, "cancel");
        long placed = create();
        add(placed, 1, 1);
        action(placed, "place");
        action(placed, "cancel");
        assertStatus(draft, "CANCELED");
        assertStatus(placed, "CANCELED");

        long started = create();
        add(started, 1, 1);
        action(started, "place");
        action(started, "start");
        rejected(started, "cancel");
        assertStatus(started, "COOKING");

        assertThat(queue.pending()).isEmpty();
        exporter.export();
        assertStats(report.report(START, END), 0, "0.00");
    }

    @Test
    void issuingAndEnqueueingRollBackTogether() throws Exception {
        long id = cooked();
        db.execute("alter table completed_order_outbox add constraint test_queue_failure check (total = 0)");
        try {
            assertThatThrownBy(() -> action(id, "issue"))
                    .hasRootCauseInstanceOf(org.postgresql.util.PSQLException.class);
            assertStatus(id, "READY");
            assertThat(queue.pending()).isEmpty();
        } finally {
            db.execute("alter table completed_order_outbox drop constraint test_queue_failure");
        }
        action(id, "issue");
        assertStatus(id, "ISSUED");
        assertThat(queue.pending()).hasSize(1);
    }

    @Test
    void unavailableEndpointLeavesIssuedOrderPendingAndNewExporterRecovers() throws Exception {
        long id = cooked();
        action(id, "issue");
        var unavailable = new ClickHouseReportRepository("http://127.0.0.1:1", SCHEMA, USER, PASSWORD);
        new CompletedOrdersExport(queue, unavailable).export();
        assertStatus(id, "ISSUED");
        assertThat(queue.pending()).hasSize(1);
        assertStats(report.report(START, END), 0, "0.00");

        new CompletedOrdersExport(queue, report).export();
        assertThat(queue.pending()).isEmpty();
        assertStats(report.report(START, END), 1, "249.00");
        mvc.perform(get("/analytics").param("from", DATE.toString()).param("to", DATE.toString()))
                .andExpect(status().isOk()).andExpect(content().string(containsString("249.00")));
    }

    @Test
    void acknowledgedClickHouseWriteWithPendingQueueDoesNotDoubleCountAfterRetry() throws Exception {
        when(clock.instant()).thenReturn(END.minusNanos(1000));
        action(cooked(), "issue");
        report.append(queue.pending());
        assertThat(queue.pending()).hasSize(1);

        exporter.export();

        assertThat(queue.pending()).isEmpty();
        assertThat(clickHouse("select count() from " + SCHEMA + ".completed_order").strip()).isEqualTo("2");
        assertStats(report.report(START, END), 1, "249.00");
        assertStats(report.report(END, END.plusSeconds(86400)), 0, "0.00");
    }

    private long create() throws Exception {
        String redirect = mvc.perform(post("/orders")).andExpect(status().is3xxRedirection())
                .andReturn().getResponse().getRedirectedUrl();
        return Long.parseLong(redirect.substring("/orders/".length()));
    }

    private long cooked() throws Exception {
        long id = create();
        add(id, 1, 1);
        action(id, "place");
        action(id, "start");
        ready(id, line(id, 1));
        return id;
    }

    private void add(long id, long menuId, int quantity) throws Exception {
        mvc.perform(post(path(id) + "/add").param("menuId", Long.toString(menuId))
                        .param("quantity", Integer.toString(quantity)))
                .andExpect(redirectedUrl(path(id))).andExpect(flash().attributeCount(0));
    }

    private void action(long id, String action) throws Exception {
        mvc.perform(post(path(id) + "/" + action))
                .andExpect(redirectedUrl(path(id))).andExpect(flash().attributeCount(0));
    }

    private void rejected(long id, String action) throws Exception {
        mvc.perform(post(path(id) + "/" + action))
                .andExpect(redirectedUrl(path(id))).andExpect(flash().attributeExists("error"));
    }

    private void ready(long id, long line) throws Exception {
        mvc.perform(post(path(id) + "/ready").param("lineId", Long.toString(line)))
                .andExpect(redirectedUrl(path(id))).andExpect(flash().attributeCount(0));
    }

    private void assertStatus(long id, String status) {
        assertThat(db.queryForObject("select status from customer_order where id = ?", String.class, id))
                .isEqualTo(status);
    }

    private long line(long orderId, long menuItem) {
        return db.queryForObject("select id from customer_order_line where order_id = ? and menu_item_id = ?",
                Long.class, orderId, menuItem);
    }

    private static void assertStats(CompletedOrdersStatsDto stats, long count, String amount) {
        assertThat(stats.count()).isEqualTo(count);
        assertThat(stats.total()).isEqualByComparingTo(new BigDecimal(amount));
    }

    private static String path(long id) {
        return "/orders/" + id;
    }

    private static String clickHouse(String sql) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(URL + "/?wait_end_of_query=1"))
                .header("X-ClickHouse-User", USER).header("X-ClickHouse-Key", PASSWORD)
                .timeout(Duration.ofSeconds(8)).POST(HttpRequest.BodyPublishers.ofString(sql)).build();
        var result = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(result.statusCode()).as(result.body()).isEqualTo(200);
        return result.body();
    }

    private static String env(String name, String fallback) {
        return System.getenv().getOrDefault(name, fallback);
    }
}
