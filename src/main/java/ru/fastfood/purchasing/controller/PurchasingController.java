package ru.fastfood.purchasing.controller;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.Map;

import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import ru.fastfood.Product;
import ru.fastfood.inventory.api.StockShortage;
import ru.fastfood.purchasing.service.PurchaseRejected;
import ru.fastfood.purchasing.service.Purchasing;

@Controller
class PurchasingController {
    private final Purchasing purchasing;

    private final StockShortage shortages;

    PurchasingController(Purchasing purchasing, StockShortage shortages) {
        this.purchasing = purchasing;
        this.shortages = shortages;
    }

    @GetMapping("/")
    String home() {
        return "redirect:/purchasing";
    }

    @GetMapping("/purchasing")
    String list(Model model) {
        model.addAttribute("purchases", purchasing.all());
        model.addAttribute("suppliers", Purchasing.SUPPLIERS);
        return "purchasing";
    }

    @PostMapping("/purchasing")
    String create(@RequestParam String supplier, RedirectAttributes redirect) {
        try {
            return "redirect:/purchasing/" + purchasing.create(supplier);
        } catch (PurchaseRejected error) {
            redirect.addFlashAttribute("error", error.getMessage());
            return "redirect:/purchasing";
        }
    }

    @GetMapping("/purchasing/replenish")
    String replenish(@RequestParam Product product, Model model, RedirectAttributes redirect) {
        var quantity = shortages.suggestedPurchase(product);
        if (quantity.isEmpty()) {
            redirect.addFlashAttribute("notice", "Дефицита по этому продукту сейчас нет.");
            return "redirect:/inventory";
        }
        model.addAttribute("product", product);
        model.addAttribute("quantity", quantity.get());
        model.addAttribute("suppliers", Purchasing.SUPPLIERS);
        return "replenish";
    }

    @PostMapping("/purchasing/replenish")
    String saveReplenishment(@RequestParam Product product, @RequestParam String supplier,
                             @RequestParam BigDecimal quantity, RedirectAttributes redirect) {
        try {
            return "redirect:/purchasing/" + purchasing.createWithLine(supplier, product, quantity);
        } catch (PurchaseRejected error) {
            redirect.addFlashAttribute("error", error.getMessage());
            redirect.addAttribute("product", product);
            return "redirect:/purchasing/replenish";
        }
    }

    @GetMapping("/purchasing/{id}")
    String details(@PathVariable long id, Model model, RedirectAttributes redirect) {
        try {
            model.addAttribute("purchase", purchasing.get(id));
            model.addAttribute("lines", purchasing.lines(id));
            model.addAttribute("products", Product.values());
            return "purchase";
        } catch (PurchaseRejected error) {
            redirect.addFlashAttribute("error", error.getMessage());
            return "redirect:/purchasing";
        }
    }

    @PostMapping("/purchasing/{id}/{action}")
    String change(@PathVariable long id, @PathVariable String action,
                  @RequestParam Map<String, String> form, RedirectAttributes redirect) {
        try {
            switch (action) {
                case "add-line" -> purchasing.addLine(id, Product.valueOf(form.getOrDefault("product", "")),
                        new BigDecimal(form.getOrDefault("quantity", "")));
                case "remove-line" -> purchasing.removeLine(id, Long.parseLong(form.getOrDefault("lineId", "")));
                case "send" -> purchasing.send(id);
                case "reply" -> purchasing.checkReply(id);
                case "ship" -> purchasing.ship(id);
                case "arrive" -> purchasing.arrive(id);
                case "pass" -> purchasing.passInspection(id, expiryDates(form));
                case "fail" -> purchasing.failInspection(id);
                case "accept" -> purchasing.accept(id);
                case "return" -> purchasing.startReturn(id);
                case "finish-return" -> purchasing.finishReturn(id);
                default -> throw new PurchaseRejected("Неизвестное действие.");
            }
        } catch (PurchaseRejected error) {
            redirect.addFlashAttribute("error", error.getMessage());
        } catch (IllegalArgumentException | DateTimeParseException error) {
            redirect.addFlashAttribute("error", "Проверьте значения в форме.");
        } catch (DataAccessException error) {
            redirect.addFlashAttribute("error", "Не удалось сохранить изменения. Повторите попытку.");
        }
        return "redirect:/purchasing/" + id;
    }

    private Map<Long, LocalDate> expiryDates(Map<String, String> form) {
        Map<Long, LocalDate> dates = new HashMap<>();
        form.forEach((key, value) -> {
            if (key.startsWith("expires-") && !value.isBlank()) {
                dates.put(Long.parseLong(key.substring("expires-".length())), LocalDate.parse(value));
            }
        });
        return dates;
    }
}
