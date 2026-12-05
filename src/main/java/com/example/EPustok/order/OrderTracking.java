package com.example.EPustok.order;
import com.example.EPustok.identity.UserRepository;
import com.example.EPustok.payment.PaymentCompletedEvent;
import java.util.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
@Service @Transactional(readOnly=true) public class OrderTracking {
private static final String LATEST=" FROM payment_payments p WHERE p.order_id=o.id ORDER BY p.created_at DESC,p.id DESC LIMIT 1)";
private static final String LIST="SELECT o.*,(SELECT p.gateway"+LATEST+" AS gateway,(SELECT p.status"+LATEST+" AS payment_status,(SELECT p.refunded_amount"+LATEST+" AS refunded_amount FROM purchase_order o ";
private final JdbcTemplate jdbc;private final UserRepository users;private final ApplicationEventPublisher events;
public OrderTracking(JdbcTemplate jdbc,UserRepository users,ApplicationEventPublisher events){this.jdbc=jdbc;this.users=users;this.events=events;}
private int offset(int page){if(page<0||page>1000000)throw new ResponseStatusException(HttpStatus.BAD_REQUEST);return page*20;}
private long uid(String email){return users.findByEmailIgnoreCase(email).orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED)).getId();}
/** Each row carries "gateway", "payment_status" and "refunded_amount": all null when no payment row exists yet. */
@PreAuthorize("hasAnyRole('BUYER','MERCHANT')") public List<Map<String,Object>> mine(String email,int page){long id=uid(email);return jdbc.queryForList(LIST+"WHERE o.buyer_id=? ORDER BY o.created_at DESC,o.id LIMIT 20 OFFSET ?",id,offset(page));}
/** Admin list. Each row carries the payment columns, like mine(). */
@PreAuthorize("hasRole('ADMIN')") public List<Map<String,Object>> all(int page){return jdbc.queryForList(LIST+"ORDER BY o.created_at DESC,o.id LIMIT 20 OFFSET ?",offset(page));}
@PreAuthorize("hasRole('ADMIN')") public Map<String,Object> detail(UUID id){var rows=jdbc.queryForList("SELECT * FROM purchase_order WHERE id=?",id);if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND);return rows.get(0);}
@PreAuthorize("hasRole('ADMIN')") public List<Map<String,Object>> items(UUID id){detail(id);return jdbc.queryForList("SELECT i.title,i.seller_id,i.unit_price,i.quantity,i.unit_price*i.quantity AS subtotal,i.commission_rate,i.commission_amount,i.commission_reversed_at,s.status AS shipment_status FROM order_item i JOIN seller_shipment s ON s.order_id=i.order_id AND s.seller_id=i.seller_id WHERE i.order_id=? ORDER BY i.id",id);}
/** The order's shipments with their refunds, including who recorded each refund. */
@PreAuthorize("hasRole('ADMIN')") public List<Map<String,Object>> shipments(UUID id){detail(id);return ShipmentViews.forAdmin(jdbc,id);}
/** Targets accepted by the status forms. Legal transitions are defined by OrderState. */
public enum Status { PLACED, PROCESSING, SHIPPED, DELIVERY_FAILED, DELIVERED, RETURNED }
/**
 * Buyer cancellation is allowed only while the order and every shipment are in a state the buyer may cancel from,
 * and the order is not paid: a paid order is cancelled with a refund by an admin (OrderRefunds). The order row lock
 * serializes this with shipment updates.
 */
@PreAuthorize("hasAnyRole('BUYER','MERCHANT')") @Transactional public void cancel(String email,UUID id){
long buyer=uid(email);
var rows=jdbc.queryForList("SELECT status FROM purchase_order WHERE id=? AND buyer_id=? FOR UPDATE",id,buyer);
if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND);
OrderState order=OrderState.valueOf(String.valueOf(rows.get(0).get("status")));
if(order==OrderState.CANCELLED)throw conflict("This order is already cancelled.");
if(OrderCancellation.paymentCompleted(jdbc,id))throw conflict("This order is already paid. Ask an admin to cancel it with a refund.");
var shipments=OrderCancellation.shipmentStates(jdbc,id);
if(!order.buyerMayCancel()||!shipments.stream().allMatch(OrderState::buyerMayCancel))throw conflict("This order can no longer be cancelled because a seller has started processing it.");
OrderCancellation.apply(jdbc,id);
}
/** Admin cancellation of an unpaid order before anything is shipped. A paid order needs OrderRefunds.cancelAndRefund. */
@PreAuthorize("hasRole('ADMIN')") @Transactional public void cancelUnpaid(UUID id){
ShipmentService.lockOrder(jdbc,id);
OrderState order=OrderState.valueOf(String.valueOf(detail(id).get("status")));
if(order==OrderState.CANCELLED)throw conflict("This order is already cancelled.");
if(OrderCancellation.paymentCompleted(jdbc,id))throw conflict("This order is already paid. Use Cancel and refund.");
var shipments=OrderCancellation.shipmentStates(jdbc,id);
if(!order.adminMayCancel()||!shipments.stream().allMatch(OrderState::adminMayCancel))throw conflict("This order can no longer be cancelled because it has been shipped.");
OrderCancellation.apply(jdbc,id);
}
@PreAuthorize("hasRole('ADMIN')") @Transactional public void advance(UUID id,Status next){advanceAll(id,next,null);}
/** reason is kept only for a failed delivery. */
@PreAuthorize("hasRole('ADMIN')") @Transactional public void advance(UUID id,Status next,String reason){advanceAll(id,next,reason);}
/** Moves every shipment still being fulfilled (not cancelled or returned) one step together. */
private void advanceAll(UUID id,Status next,String reason){
if(next==Status.PLACED)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Choose the next status");
OrderState target=OrderState.valueOf(next.name());
OrderState previous=OrderState.stepBefore(target).orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST));
String note=ShipmentService.note(reason);
ShipmentService.lockOrder(jdbc,id);
if(target.requiresPaymentToEnter())ShipmentService.requirePaid(jdbc,id);
var states=OrderCancellation.shipmentStates(jdbc,id).stream().filter(state -> !state.returnsStockOnEntry()).toList();
if(states.isEmpty()||!states.stream().allMatch(state -> state.canTransitionTo(target)))throw conflict("Shipments have different statuses. Update each shipment separately.");
if(target.returnsStockOnEntry())OrderCancellation.lockStock(jdbc,id);
var sellers=jdbc.queryForList("SELECT seller_id FROM seller_shipment WHERE order_id=? AND status=? ORDER BY seller_id",Long.class,id,previous.name());
jdbc.update("UPDATE seller_shipment SET status=? WHERE order_id=? AND status=?",target.name(),id,previous.name());
Long actor=ShipmentService.actor(users);
for(Long seller:sellers)ShipmentService.entered(jdbc,events,id,seller,target,actor,note);
if(ShipmentService.recompute(jdbc,id))events.publishEvent(new PaymentCompletedEvent(id));
}
private static ResponseStatusException conflict(String reason){return new ResponseStatusException(HttpStatus.CONFLICT,reason);}
}
