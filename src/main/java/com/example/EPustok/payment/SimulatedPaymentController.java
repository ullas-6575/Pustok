package com.example.EPustok.payment;

import java.util.Map;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * The simulated gateway page and the callback it posts to. Both are under /buyer/**, so they need the signed-in buyer
 * of the order, and the callback also needs the CSRF token; it is additionally protected by the gateway's signature.
 */
@Controller
public class SimulatedPaymentController {
    private final PaymentService payments;

    public SimulatedPaymentController(PaymentService payments) {
        this.payments = payments;
    }

    @GetMapping("/buyer/orders/{id}/sandbox-payment")
    public String page(Authentication a, @PathVariable UUID id, Model model, RedirectAttributes flash) {
        var checkout = payments.simulatedCheckout(a.getName(), id);
        if (checkout.isEmpty()) {
            flash.addFlashAttribute("message", "There is no simulated payment waiting for this order.");
            return "redirect:/buyer/orders/" + id;
        }
        model.addAttribute("checkout", checkout.get());
        return "sandbox-payment";
    }

    @PostMapping("/buyer/orders/{id}/payment/callback")
    public String callback(Authentication a, @PathVariable UUID id, @RequestParam Map<String, String> fields,
                           RedirectAttributes flash) {
        try {
            flash.addFlashAttribute("message", message(payments.handleCallback(a.getName(), id, fields)));
        } catch (ResponseStatusException e) {
            if (e.getReason() == null) {
                throw e;
            }
            flash.addFlashAttribute("message", e.getReason());
        }
        return "redirect:/buyer/orders/" + id;
    }

    private static String message(PaymentService.CallbackResult result) {
        if (result.replayed()) {
            return "This payment response was already received. Nothing was changed.";
        }
        return switch (result.outcome()) {
            case SUCCESS -> "Simulated payment completed. No money moved. Your order is now processing.";
            case FAILURE -> "Simulated payment failed. You can retry below.";
            case CANCEL -> "Simulated payment cancelled. You can retry below.";
        };
    }
}
