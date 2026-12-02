package com.example.EPustok.order;
import java.util.*;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.server.ResponseStatusException;
@Controller public class ShipmentController {
private final ShipmentService service;
public ShipmentController(ShipmentService service){this.service=service;}
@GetMapping("/seller/orders") public String mine(Authentication a,@RequestParam(defaultValue="0") int page,Model m){var orders=service.mine(a.getName(),page);Map<Object,Object> items=new HashMap<>();Map<Object,String> next=new HashMap<>();Set<Object> failable=new HashSet<>();for(var order:orders){items.put(order.get("id"),service.items(a.getName(),(UUID)order.get("id")));String step=sellerStep(order);if(step!=null)next.put(order.get("id"),step);if(OrderState.valueOf(String.valueOf(order.get("status"))).canTransitionTo(OrderState.DELIVERY_FAILED))failable.add(order.get("id"));}m.addAttribute("orders",orders);m.addAttribute("shipmentItems",items);m.addAttribute("nextStatus",next);m.addAttribute("deliveryFailable",failable);m.addAttribute("page",page);return "seller-orders";}
/** The status the seller may set now, or null: no legal step, delivery (admin only), or payment still missing. */
private static String sellerStep(Map<String,Object> order){
boolean ready=Boolean.TRUE.equals(order.get("payment_ready"));
return OrderState.valueOf(String.valueOf(order.get("status"))).nextStep().filter(ShipmentService::sellerMaySet).filter(s -> ready||!s.requiresPaymentToEnter()).map(Enum::name).orElse(null);
}
@PostMapping("/seller/orders/{id}/status") public String update(Authentication a,@PathVariable UUID id,@RequestParam OrderTracking.Status status,@RequestParam(required=false) String reason,RedirectAttributes flash){try{service.advance(a.getName(),id,status,reason);}catch(ResponseStatusException e){flash.addFlashAttribute("message",e.getReason());}return "redirect:/seller/orders";}
@PostMapping("/admin/orders/{id}/shipments/{seller}/status") public String admin(@PathVariable UUID id,@PathVariable long seller,@RequestParam OrderTracking.Status status,@RequestParam(required=false) String reason,RedirectAttributes flash){try{service.adminAdvance(id,seller,status,reason);}catch(ResponseStatusException e){flash.addFlashAttribute("message",e.getReason());}return "redirect:/admin/orders/"+id;}
}
