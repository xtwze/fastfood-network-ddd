package ru.fastfood.inventory.controller;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import ru.fastfood.Product;
import ru.fastfood.inventory.service.Inventory;
import ru.fastfood.inventory.service.StockRejected;
import ru.fastfood.inventory.service.Stocktaking;

@Controller
class InventoryController {
    private final Inventory inventory;
    private final Stocktaking stocktaking;

    InventoryController(Inventory inventory, Stocktaking stocktaking) {
        this.inventory = inventory;
        this.stocktaking = stocktaking;
    }

    @GetMapping("/inventory")
    String stock(Model model) {
        var overview = inventory.overview();
        model.addAttribute("overview", overview);
        model.addAttribute("counts", stocktaking.recentCounts());
        model.addAttribute("expired", overview.batches().stream()
                .filter(batch -> batch.expiresOn().isBefore(overview.date()) && batch.quantity().signum() > 0)
                .toList());
        return "inventory";
    }

    @PostMapping("/inventory/{product}/consume")
    String consume(@PathVariable Product product, @RequestParam BigDecimal quantity, RedirectAttributes redirect) {
        try {
            inventory.consume(product, quantity);
            redirect.addFlashAttribute("notice", "Расход зарегистрирован.");
        } catch (StockRejected error) {
            redirect.addFlashAttribute("error", error.getMessage());
        }
        return "redirect:/inventory";
    }

    @PostMapping("/inventory/write-off")
    String writeOff(RedirectAttributes redirect) {
        int count = inventory.writeOffExpired();
        redirect.addFlashAttribute("notice", "Списано партий: " + count);
        return "redirect:/inventory";
    }

    @GetMapping("/inventory/{product}/count")
    String countForm(@PathVariable Product product, Model model) {
        model.addAttribute("product", product);
        model.addAttribute("countForm", stocktaking.form(product));
        return "inventory-count-form";
    }

    @PostMapping("/inventory/{product}/count")
    String record(@PathVariable Product product, @RequestParam long version,
                  @RequestParam Map<String, String> form, RedirectAttributes redirect) {
        try {
            // поля actual-* разбираем в пары: ID партии и сколько нашли на складе
            Map<Long, BigDecimal> actual = new HashMap<>();
            form.forEach((key, value) -> {
                if (key.startsWith("actual-") && !value.isBlank()) {
                    actual.put(Long.parseLong(key.substring("actual-".length())), new BigDecimal(value));
                }
            });
            return "redirect:/inventory/counts/" + stocktaking.record(product, version, actual);
        } catch (StockRejected error) {
            redirect.addFlashAttribute("error", error.getMessage());
        } catch (NumberFormatException error) {
            redirect.addFlashAttribute("error", "Проверьте фактические количества в форме.");
        }
        return "redirect:/inventory/" + product + "/count";
    }

    @GetMapping("/inventory/counts/{id}")
    String review(@PathVariable long id, Model model, RedirectAttributes redirect) {
        try {
            model.addAttribute("count", stocktaking.get(id));
            model.addAttribute("lines", stocktaking.lines(id));
            return "inventory-count";
        } catch (StockRejected error) {
            redirect.addFlashAttribute("error", error.getMessage());
            return "redirect:/inventory";
        }
    }

    @PostMapping("/inventory/counts/{id}/apply")
    String apply(@PathVariable long id, RedirectAttributes redirect) {
        try {
            stocktaking.apply(id);
        } catch (StockRejected error) {
            redirect.addFlashAttribute("error", error.getMessage());
        }
        return "redirect:/inventory/counts/" + id;
    }
}
