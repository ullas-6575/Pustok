package com.example.EPustok.order;

import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Admin refund forms of the order page. /admin/** is restricted to ADMIN, and OrderRefunds checks the role again. */
@Controller
public class OrderRefundController {
    private final OrderRefunds refunds;

    public OrderRefundController(OrderRefunds refunds) {
        this.refunds = refunds;
    }

    @PostMapping("/admin/orders/{id}/refund")
    public String cancelAndRefund(Authentication a, @PathVariable UUID id,
                                  @RequestParam(required = false) String reason, RedirectAttributes flash) {
        return result(id, flash, () -> refunds.cancelAndRefund(a.getName(), id, reason));
    }

    @PostMapping("/admin/orders/{id}/shipments/{seller}/refund")
    public String refundShipment(Authentication a, @PathVariable UUID id, @PathVariable long seller,
                                 @RequestParam OrderState seen,
                                 @RequestParam(required = false) String reason, RedirectAttributes flash) {
        return result(id, flash, () -> refunds.refundShipment(a.getName(), id, seller, seen, reason));
    }

    private static String result(UUID id, RedirectAttributes flash, Supplier<OrderRefunds.Summary> action) {
        try {
            flash.addFlashAttribute("message", message(action.get()));
        } catch (ResponseStatusException e) {
            if (e.getReason() == null || e.getStatusCode().value() == 404) {
                throw e;
            }
            flash.addFlashAttribute("message", e.getReason());
        }
        return "redirect:/admin/orders/" + id;
    }

    private static String message(OrderRefunds.Summary summary) {
        if (summary.shipments() == 0) {
            return "Already refunded. Nothing was changed.";
        }
        return "Refund of BDT " + summary.amount() + " recorded." + (summary.manual()
                ? " Return the money to the buyer yourself: no gateway handled it."
                : " The simulated gateway accepted it; no real money moved.");
    }
}
