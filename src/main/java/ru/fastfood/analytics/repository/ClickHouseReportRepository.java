package ru.fastfood.analytics.repository;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;

import ru.fastfood.analytics.dto.CompletedOrdersStatsDto;
import ru.fastfood.orders.api.CompletedOrders.Entry;

@Repository
public class ClickHouseReportRepository {
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final URI endpoint;
    private final String user;
    private final String password;

    public ClickHouseReportRepository(@Value("${fastfood.analytics.url}") String url,
                     @Value("${fastfood.analytics.database}") String database,
                     @Value("${fastfood.analytics.user}") String user,
                     @Value("${fastfood.analytics.password}") String password) {
        this.endpoint = URI.create(url + "/?wait_end_of_query=1&async_insert=0&database="
                + URLEncoder.encode(database, StandardCharsets.UTF_8));
        this.user = user;
        this.password = password;
    }

    public void append(List<Entry> entries) throws IOException, InterruptedException {
        createTable();
        String values = entries.stream().map(entry -> "(%d, fromUnixTimestamp64Micro(%d), %s)".formatted(
                entry.orderId(), micros(entry.issuedAt()), entry.total().toPlainString()))
                .collect(Collectors.joining(", "));
        query("insert into completed_order (order_id, issued_at, total) values " + values);
    }

    public CompletedOrdersStatsDto report(Instant from, Instant until) throws IOException, InterruptedException {
        createTable();
        // при повторной отправке строк может быть несколько, в отчёте считаем каждый ID один раз
        String result = query("""
                select count(), sum(order_total)
                from (
                    select order_id, any(total) as order_total
                    from completed_order
                    where issued_at >= fromUnixTimestamp64Micro(%d) and issued_at < fromUnixTimestamp64Micro(%d)
                    group by order_id
                )
                format TSV
                """.formatted(micros(from), micros(until)));
        String[] parts = result.strip().split("\t");
        return new CompletedOrdersStatsDto(Long.parseLong(parts[0]), new BigDecimal(parts[1]));
    }

    private void createTable() throws IOException, InterruptedException {
        query("""
                create table if not exists completed_order (
                    order_id UInt64,
                    issued_at DateTime64(6, 'UTC'),
                    total Decimal(20, 2)
                ) engine = MergeTree order by (issued_at, order_id)
                """);
    }

    private String query(String sql) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(endpoint)
                .header("X-ClickHouse-User", user)
                .header("X-ClickHouse-Key", password)
                .timeout(Duration.ofSeconds(4))
                .POST(HttpRequest.BodyPublishers.ofString(sql))
                .build();
        var response = http.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IOException("ClickHouse вернул HTTP " + response.statusCode());
        }
        return response.body();
    }

    private static long micros(Instant time) {
        return time.getEpochSecond() * 1_000_000 + time.getNano() / 1_000;
    }
}
