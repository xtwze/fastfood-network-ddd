package ru.fastfood.analytics.service;

import java.io.IOException;
import java.time.Clock;
import java.time.LocalDate;

import org.springframework.stereotype.Service;

import ru.fastfood.analytics.dto.CompletedOrdersStatsDto;
import ru.fastfood.analytics.repository.ClickHouseReportRepository;

@Service
public class AnalyticsReportService {
    private final ClickHouseReportRepository repository;
    private final Clock clock;

    AnalyticsReportService(ClickHouseReportRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    public CompletedOrdersStatsDto report(LocalDate start, LocalDate end)
            throws IOException, InterruptedException {
        var zone = clock.getZone();
        return repository.report(start.atStartOfDay(zone).toInstant(),
                end.plusDays(1).atStartOfDay(zone).toInstant());
    }
}
