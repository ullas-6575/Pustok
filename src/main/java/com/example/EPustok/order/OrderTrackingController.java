package com.example.EPustok.order;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.*;
import org.springframework.ui.Model;
import org.springframework.security.core.Authentication;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.server.ResponseStatusException;
import com.example.EPustok.payment.PaymentService;
@Controller public class OrderTrackingController {
private final OrderTracking orders;
private final PaymentService payments;
public OrderTrackingController(OrderTracking orders,PaymentService payments){this.orders=orders;this.payments=payments;}
@GetMapping("/buyer/orders") public String mine(Authentication a,@RequestParam(defaultValue="0") int page,Model m){m.addAttribute("orders",orders.mine(a.getName(),page));m.addAttribute("adminView",false);m.addAttribute("page",page);return "orders";}
@PostMapping("/buyer/orders/{id}/cancel") public String cancel(Authentication a,@PathVariable UUID id,RedirectAttributes flash){try{orders.cancel(a.getName(),id);flash.addFlashAttribute("message","Order cancelled. Stock has been restored.");}catch(ResponseStatusException e){if(e.getStatusCode().value()==404)throw e;flash.addFlashAttribute("message",e.getReason());}return "redirect:/buyer/orders/"+id;}
@GetMapping("/admin/orders") public String all(@RequestParam(defaultValue="0") int page,Model m){m.addAttribute("orders",orders.all(page));m.addAttribute("adminView",true);m.addAttribute("page",page);return "orders";}
@GetMapping("/admin/orders/{id}") public String detail(@PathVariable UUID id,Model m){
var order=orders.detail(id);var items=orders.items(id);var payment=payments.paymentForAdmin(id).orElse(null);
m.addAttribute("order",order);m.addAttribute("items",items);m.addAttribute("payment",payment);m.addAttribute("paymentLabel",CheckoutController.paymentLabel(payment));
m.addAttribute("actions",OrderActions.of(String.valueOf(order.get("status")),items.stream().map(i -> (String)i.get("shipment_status")).toList(),payment));
m.addAttribute("shipments",orders.shipments(id));
// The commission still due, and the part reversed because the sale was cancelled, returned or refunded.
m.addAttribute("commissionTotal",commission(items,false));
m.addAttribute("commissionReversed",commission(items,true));
m.addAttribute("adminView",true);return "order-confirmation";}
private static BigDecimal commission(List<Map<String,Object>> items,boolean reversed){
return items.stream().filter(i -> (i.get("commission_reversed_at")!=null)==reversed).map(i -> (BigDecimal)i.get("commission_amount")).filter(Objects::nonNull).reduce(BigDecimal::add).orElse(null);
}
@PostMapping("/admin/orders/{id}/status") public String status(@PathVariable UUID id,@RequestParam OrderTracking.Status status,@RequestParam(required=false) String reason,RedirectAttributes flash){try{orders.advance(id,status,reason);}catch(ResponseStatusException e){flash.addFlashAttribute("message",e.getReason());}return "redirect:/admin/orders/"+id;}
@PostMapping("/admin/orders/{id}/cancel") public String adminCancel(@PathVariable UUID id,RedirectAttributes flash){try{orders.cancelUnpaid(id);flash.addFlashAttribute("message","Order cancelled. Stock has been restored.");}catch(ResponseStatusException e){if(e.getStatusCode().value()==404)throw e;flash.addFlashAttribute("message",e.getReason());}return "redirect:/admin/orders/"+id;}
}
