package ru.fastfood.analytics;

import java.io.IOException;
import java.time.Clock;
import java.time.LocalDate;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
class AnalyticsController {
    private final ClickHouseReport clickHouse;
    private final Clock clock;

    AnalyticsController(ClickHouseReport clickHouse, Clock clock) {
        this.clickHouse = clickHouse;
        this.clock = clock;
    }

    @GetMapping("/analytics")
    String report(@RequestParam(required = false) LocalDate from, @RequestParam(required = false) LocalDate to,
                  Model model, HttpServletResponse response) {
        // если юзер не выбрал период, показываем отчёт за сегодня
        LocalDate today = LocalDate.now(clock);
        LocalDate start = from == null ? today : from;
        LocalDate end = to == null ? today : to;
        model.addAttribute("from", start);
        model.addAttribute("to", end);

        if (end.isBefore(start) || start.getYear() < 1900 || end.getYear() > 2298) {
            model.addAttribute("error", "Проверьте даты отчёта. Начало должно быть не позже окончания.");
            return "analytics";
        }

        try {
            model.addAttribute("stats", clickHouse.report(start.atStartOfDay(clock.getZone()).toInstant(),
                    end.plusDays(1).atStartOfDay(clock.getZone()).toInstant()));
        } catch (IOException error) {
            response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
            model.addAttribute("error", "ClickHouse временно недоступен. Повторите запрос позже.");
        } catch (InterruptedException error) {
            response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
            Thread.currentThread().interrupt();
            model.addAttribute("error", "Запрос отчёта прерван. Повторите попытку.");
        }
        return "analytics";
    }
}
