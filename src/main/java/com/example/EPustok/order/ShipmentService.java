package com.example.EPustok.order;
import com.example.EPustok.identity.UserRepository;
import com.example.EPustok.payment.PaymentCompletedEvent;
import java.util.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
/**
 * Shipments of the signed-in user's own sales. Approved sellers sell new books; any buyer can sell a used book, so
 * both roles are allowed. Every query is scoped to the caller's user id.
 */
@Service @Transactional(readOnly=true) public class ShipmentService {
static final int MAX_REASON=500;
private final JdbcTemplate jdbc;private final UserRepository users;private final ApplicationEventPublisher events;
public ShipmentService(JdbcTemplate jdbc,UserRepository users,ApplicationEventPublisher events){this.jdbc=jdbc;this.users=users;this.events=events;}
private long seller(String email){return users.findByEmailIgnoreCase(email).orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED)).getId();}
/**
 * Cancelled shipments are listed only when they were refunded, so the seller can see what happened to the money.
 * "payment_ready" is true for a completed payment or cash on delivery. The refund_* columns are null without a refund.
 */
@PreAuthorize("hasAnyRole('BUYER','SELLER')") public List<Map<String,Object>> mine(String email,int page){if(page<0||page>1000000)throw new ResponseStatusException(HttpStatus.BAD_REQUEST);return jdbc.queryForList("SELECT o.id,o.recipient_name,o.phone,o.address,o.created_at,s.status,s.delivery_failed_at,s.delivery_failure_reason,s.returned_at,r.amount AS refund_amount,r.method AS refund_method,r.reason AS refund_reason,r.created_at AS refunded_at,EXISTS(SELECT 1 FROM payment_payments p WHERE p.order_id=o.id AND (p.status='COMPLETED' OR p.gateway='COD')) AS payment_ready FROM seller_shipment s JOIN purchase_order o ON o.id=s.order_id LEFT JOIN payment_refunds r ON r.order_id=s.order_id AND r.seller_id=s.seller_id WHERE s.seller_id=? AND (s.status<>'CANCELLED' OR r.id IS NOT NULL) ORDER BY o.created_at DESC,o.id LIMIT 20 OFFSET ?",seller(email),page*20);}
@PreAuthorize("hasAnyRole('BUYER','SELLER')") public List<Map<String,Object>> items(String email,UUID id){long seller=seller(email);return jdbc.queryForList("SELECT title,quantity,unit_price,commission_rate,commission_amount,commission_reversed_at,unit_price*quantity-commission_amount AS seller_amount FROM order_item WHERE order_id=? AND seller_id=? ORDER BY id",id,seller);}
@PreAuthorize("hasAnyRole('BUYER','SELLER')") @Transactional public void advance(String email,UUID id,OrderTracking.Status next){advanceOwn(email,id,next,null);}
/** reason is kept only for a failed delivery. */
@PreAuthorize("hasAnyRole('BUYER','SELLER')") @Transactional public void advance(String email,UUID id,OrderTracking.Status next,String reason){advanceOwn(email,id,next,reason);}
@PreAuthorize("hasRole('ADMIN')") @Transactional public void adminAdvance(UUID id,long seller,OrderTracking.Status next){update(id,seller,next,actor(users),null);}
@PreAuthorize("hasRole('ADMIN')") @Transactional public void adminAdvance(UUID id,long seller,OrderTracking.Status next,String reason){update(id,seller,next,actor(users),reason);}
/**
 * Sellers move a shipment up to SHIPPED and report a failed delivery. An admin confirms delivery, and only an admin
 * confirms the parcel's return: that restocks the books and reopens used-book listings, which a seller must not do alone.
 */
static boolean sellerMaySet(OrderState target){return target!=OrderState.PLACED&&target!=OrderState.DELIVERED&&target!=OrderState.RETURNED&&target!=OrderState.CANCELLED;}
private void advanceOwn(String email,UUID id,OrderTracking.Status next,String reason){
if(!sellerMaySet(OrderState.valueOf(next.name())))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Sellers cannot set this status");
long seller=seller(email);
update(id,seller,next,seller,reason);
}
private void update(UUID id,long seller,OrderTracking.Status next,Long actor,String reason){
OrderState target=OrderState.valueOf(next.name());
OrderState previous=OrderState.stepBefore(target).orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST));
String note=note(reason);
requireShipment(jdbc,id,seller);
lockOrder(jdbc,id);
if(target.requiresPaymentToEnter())requirePaid(jdbc,id);
if(target.returnsStockOnEntry())OrderCancellation.lockStock(jdbc,id);
if(jdbc.update("UPDATE seller_shipment SET status=? WHERE order_id=? AND seller_id=? AND status=?",target.name(),id,seller,previous.name())!=1)throw new ResponseStatusException(HttpStatus.CONFLICT,"Shipment changed or transition is invalid");
entered(jdbc,events,id,seller,target,actor,note);
if(recompute(jdbc,id))events.publishEvent(new PaymentCompletedEvent(id));
}
/**
 * Everything that follows a shipment entering a state, after the guarded status update succeeded: the audit columns
 * and notification of a failed delivery or return, and the goods of a returned parcel.
 */
static void entered(JdbcTemplate jdbc,ApplicationEventPublisher events,UUID id,long seller,OrderState target,Long actor,String reason){
if(target==OrderState.DELIVERY_FAILED)jdbc.update("UPDATE seller_shipment SET delivery_failed_at=CURRENT_TIMESTAMP,delivery_failed_by=?,delivery_failure_reason=? WHERE order_id=? AND seller_id=?",actor,reason,id,seller);
else if(target==OrderState.RETURNED)jdbc.update("UPDATE seller_shipment SET returned_at=CURRENT_TIMESTAMP,returned_by=? WHERE order_id=? AND seller_id=?",actor,id,seller);
else return;
if(target.returnsStockOnEntry())OrderCancellation.returnGoods(jdbc,id,seller);
events.publishEvent(new ShipmentProblemEvent(id,seller,target));
}
/** The signed-in account's id for the audit columns, or null when there is none. */
static Long actor(UserRepository users){
var login=SecurityContextHolder.getContext().getAuthentication();
if(login==null)return null;
return users.findByEmailIgnoreCase(login.getName()).map(u -> u.getId()).orElse(null);
}
/** Trimmed, or null when blank. */
static String note(String reason){
if(reason==null||reason.isBlank())return null;
String trimmed=reason.trim();
if(trimmed.length()>MAX_REASON)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"The reason can have at most "+MAX_REASON+" characters.");
return trimmed;
}
/**
 * The shipment must belong to the caller before anything else about the order is checked or revealed. Another seller's
 * shipment, an unknown order and an unknown shipment all get the same 404, so a paid or unpaid order cannot be told apart.
 */
static void requireShipment(JdbcTemplate jdbc,UUID id,long seller){
Integer found=jdbc.queryForObject("SELECT COUNT(*) FROM seller_shipment WHERE order_id=? AND seller_id=?",Integer.class,id,seller);
if(found==null||found==0)throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Shipment not found.");
}
/** Locks the order row with FOR UPDATE. An unknown order id is a 404. */
static void lockOrder(JdbcTemplate jdbc,UUID id){
var rows=jdbc.query("SELECT id FROM purchase_order WHERE id=? FOR UPDATE",(r,n)->r.getObject(1,UUID.class),id);
if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Order not found.");
}
/** Shipments can move to PROCESSING or SHIPPED only when the order is paid: a COMPLETED payment or cash on delivery. */
static void requirePaid(JdbcTemplate jdbc,UUID id){
Integer paid=jdbc.queryForObject("SELECT COUNT(*) FROM payment_payments WHERE order_id=? AND (status='COMPLETED' OR gateway='COD')",Integer.class,id);
if(paid==null||paid==0)throw new ResponseStatusException(HttpStatus.CONFLICT,"The order has not been paid yet");
}
/**
 * Writes the order status derived from the shipments (OrderState.ofShipments) and, once no shipment is open any more,
 * settles a pending cash on delivery payment in the same transaction: COMPLETED for the value of the delivered
 * shipments, or FAILED when none was delivered. Returns true only when this call completed that payment, so the caller
 * publishes PaymentCompletedEvent exactly once.
 */
static boolean recompute(JdbcTemplate jdbc,UUID id){
var shipments=OrderCancellation.shipmentStates(jdbc,id);
var status=OrderState.ofShipments(shipments,OrderCancellation.paymentCompleted(jdbc,id));
if(status.isEmpty())return false;
jdbc.update("UPDATE purchase_order SET status=? WHERE id=?",status.get().name(),id);
if(shipments.stream().anyMatch(OrderState::isOpen))return false;
if(shipments.stream().anyMatch(OrderState::cashCollected))return jdbc.update("UPDATE payment_payments SET status='COMPLETED',collected_amount=(SELECT SUM(i.unit_price*i.quantity) FROM order_item i JOIN seller_shipment s ON s.order_id=i.order_id AND s.seller_id=i.seller_id WHERE i.order_id=payment_payments.order_id AND s.status='DELIVERED'),version=version+1 WHERE order_id=? AND gateway='COD' AND status='PENDING'",id)>0;
jdbc.update("UPDATE payment_payments SET status='FAILED',version=version+1 WHERE order_id=? AND status='PENDING' AND gateway='COD'",id);
return false;
}
}
