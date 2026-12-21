package ru.fastfood.orders.controller;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import ru.fastfood.orders.dto.KitchenTicketDto;
import ru.fastfood.orders.dto.OrderDto;
import ru.fastfood.orders.model.OrderStatus;
import ru.fastfood.orders.service.OrderRejected;
import ru.fastfood.orders.service.Orders;

@Controller
class OrdersController {
    private final Orders orders;

    OrdersController(Orders orders) {
        this.orders = orders;
    }

    @GetMapping("/orders")
    String board(Model model) {
        List<OrderDto> all = orders.all();
        model.addAttribute("drafts", all.stream().filter(order -> order.status() == OrderStatus.DRAFT).toList());
        model.addAttribute("kitchen", all.stream()
                .filter(order -> switch (order.status()) {
                    case PLACED, COOKING, READY -> true;
                    default -> false;
                })
                .map(order -> new KitchenTicketDto(order, orders.lines(order.id()))).toList());
        model.addAttribute("history", all.stream().filter(order -> order.status() == OrderStatus.ISSUED
                || order.status() == OrderStatus.CANCELED).toList());
        return "orders";
    }

    @PostMapping("/orders")
    String create() {
        return "redirect:/orders/" + orders.create();
    }

    @GetMapping("/orders/{id}")
    String details(@PathVariable long id, Model model, RedirectAttributes redirect) {
        try {
            var order = orders.get(id);
            var lines = orders.lines(id);
            BigDecimal total = Orders.total(lines);
            model.addAttribute("order", order);
            model.addAttribute("lines", lines);
            model.addAttribute("menu", orders.menu());
            model.addAttribute("total", total);
            return "order";
        } catch (OrderRejected error) {
            redirect.addFlashAttribute("error", error.getMessage());
            return "redirect:/orders";
        }
    }

    @PostMapping("/orders/{id}/{action}")
    String change(@PathVariable long id, @PathVariable String action,
                  @RequestParam Map<String, String> form, RedirectAttributes redirect) {
        try {
            switch (action) {
                case "add" -> orders.add(id, Long.parseLong(form.getOrDefault("menuId", "")), quantity(form));
                case "quantity" -> orders.changeQuantity(id, lineId(form), quantity(form));
                case "remove" -> orders.remove(id, lineId(form));
                case "place" -> orders.place(id);
                case "start" -> orders.start(id);
                case "ready" -> orders.ready(id, lineId(form));
                case "issue" -> orders.issue(id);
                case "cancel" -> orders.cancel(id);
                default -> throw new OrderRejected("Неизвестное действие.");
            }
        } catch (OrderRejected error) {
            redirect.addFlashAttribute("error", error.getMessage());
        } catch (NumberFormatException error) {
            redirect.addFlashAttribute("error", "Проверьте значения в форме.");
        }
        return "redirect:/orders/" + id;
    }

    private int quantity(Map<String, String> form) {
        return Integer.parseInt(form.getOrDefault("quantity", ""));
    }

    private long lineId(Map<String, String> form) {
        return Long.parseLong(form.getOrDefault("lineId", ""));
    }
}
