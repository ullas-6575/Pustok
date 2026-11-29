package com.example.EPustok.payment;

import java.util.Optional;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.server.ResponseStatusException;

@Controller
public class PaymentController {
    private final PaymentService payments;

    public PaymentController(PaymentService payments) {
        this.payments = payments;
    }

    /** The amount is never a request parameter: PaymentService reads the order total from the database. */
    @PostMapping("/buyer/orders/{id}/pay")
    public String pay(Authentication a, @PathVariable UUID id, @RequestParam String gateway,
                      @RequestParam String idempotencyKey, @RequestParam(required = false) String testCard,
                      RedirectAttributes flash) {
        try {
            PaymentRecord payment = payments.pay(a.getName(), id, gateway, idempotencyKey, testCard);
            Optional<String> continueAt = payments.checkoutPath(payment);
            if (continueAt.isPresent()) {
                // A hosted gateway needs the buyer on its payment page before the charge can complete.
                return "redirect:" + continueAt.get();
            }
            flash.addFlashAttribute("message", messageFor(payment));
        } catch (ResponseStatusException e) {
            if (e.getReason() == null) {
                // 404 (not your order) and 401 carry no user-facing reason: keep their status.
                throw e;
            }
            flash.addFlashAttribute("message", e.getReason());
        } catch (IllegalArgumentException e) {
            // Unknown gateway keys and malformed idempotency keys: show them on the order page, as the form expects.
            flash.addFlashAttribute("message", e.getMessage());
        }
        return "redirect:/buyer/orders/" + id;
    }

    /**
     * Admin routes: /admin/** is restricted to ADMIN, and PaymentService checks the role again. attempt is the hidden
     * version of the payment shown on the order page.
     */
    @PostMapping("/admin/orders/{id}/payment/confirm")
    public String confirm(@PathVariable UUID id, @RequestParam long attempt, RedirectAttributes flash) {
        return settle(id, flash, () -> payments.confirm(id, attempt), "Payment confirmed. The order is now processing.");
    }

    @PostMapping("/admin/orders/{id}/payment/fail")
    public String fail(@PathVariable UUID id, @RequestParam long attempt, RedirectAttributes flash) {
        return settle(id, flash, () -> payments.fail(id, attempt), "Payment marked as failed. The buyer can try again.");
    }

    private static String settle(UUID id, RedirectAttributes flash, Runnable action, String done) {
        try {
            action.run();
            flash.addFlashAttribute("message", done);
        } catch (ResponseStatusException e) {
            if (e.getReason() == null) {
                throw e;
            }
            flash.addFlashAttribute("message", e.getReason());
        }
        return "redirect:/admin/orders/" + id;
    }

    private static String messageFor(PaymentRecord p) {
        return switch (p.status()) {
            case COMPLETED -> "Payment completed. Your order is now processing.";
            case PENDING -> "Payment is pending. Your order status does not change until it is confirmed.";
            case FAILED -> "Payment was declined. You can try again with another method.";
            case REFUNDED -> "This payment was refunded.";
        };
    }
}
