package com.example.EPustok.order;
import org.springframework.context.ApplicationEventPublisher;
import com.example.EPustok.identity.*;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;
class ShipmentServiceTest {
private static final String LOCK="SELECT id FROM purchase_order WHERE id=? FOR UPDATE";
private static final String PAID="SELECT COUNT(*) FROM payment_payments WHERE order_id=? AND (status='COMPLETED' OR gateway='COD')";
private static final String OWN="SELECT COUNT(*) FROM seller_shipment WHERE order_id=? AND seller_id=?";
private static final String SHIP="UPDATE seller_shipment SET status=? WHERE order_id=? AND seller_id=? AND status=?";

@Test void sellerUpdateIsScopedAndCannotConfirmDelivery() throws Exception {
var jdbc=mock(JdbcTemplate.class);var users=sellerRepo();
UUID id=UUID.randomUUID();var service=new ShipmentService(jdbc,users,mock(ApplicationEventPublisher.class));
owns(jdbc,id,1);
lockExists(jdbc,id);
paid(jdbc,id,1);
when(jdbc.update(SHIP,"PROCESSING",id,7L,"PLACED")).thenReturn(1);
service.advance("s@example.com",id,OrderTracking.Status.PROCESSING);
verify(jdbc).update(SHIP,"PROCESSING",id,7L,"PLACED");
assertThrows(ResponseStatusException.class,()->service.advance("s@example.com",id,OrderTracking.Status.DELIVERED));
assertThrows(ResponseStatusException.class,()->service.advance("s@example.com",id,OrderTracking.Status.SHIPPED));
}

@Test void unpaidOrderCannotMoveToProcessing() throws Exception {
var jdbc=mock(JdbcTemplate.class);UUID id=UUID.randomUUID();var service=new ShipmentService(jdbc,sellerRepo(),mock(ApplicationEventPublisher.class));
owns(jdbc,id,1);
lockExists(jdbc,id);
paid(jdbc,id,0);
var ex=assertThrows(ResponseStatusException.class,()->service.advance("s@example.com",id,OrderTracking.Status.PROCESSING));
assertEquals(HttpStatus.CONFLICT,ex.getStatusCode());
assertEquals("The order has not been paid yet",ex.getReason());
assertNoUpdates(jdbc);
}

@Test void adminCannotShipUnpaidOrder() throws Exception {
var jdbc=mock(JdbcTemplate.class);UUID id=UUID.randomUUID();var service=new ShipmentService(jdbc,sellerRepo(),mock(ApplicationEventPublisher.class));
owns(jdbc,id,1);
lockExists(jdbc,id);
paid(jdbc,id,0);
var ex=assertThrows(ResponseStatusException.class,()->service.adminAdvance(id,7L,OrderTracking.Status.SHIPPED));
assertEquals(HttpStatus.CONFLICT,ex.getStatusCode());
assertNoUpdates(jdbc);
}

@Test void unknownOrderIsNotFoundInsteadOfServerError() throws Exception {
var jdbc=mock(JdbcTemplate.class);UUID id=UUID.randomUUID();var service=new ShipmentService(jdbc,sellerRepo(),mock(ApplicationEventPublisher.class));
when(jdbc.query(eq(LOCK),any(RowMapper.class),eq(id))).thenReturn(List.of());
var ex=assertThrows(ResponseStatusException.class,()->service.advance("s@example.com",id,OrderTracking.Status.PROCESSING));
assertEquals(HttpStatus.NOT_FOUND,ex.getStatusCode());
assertNoUpdates(jdbc);
}

/** Another seller's shipment is refused before the order's payment is looked at, so a paid order cannot be told apart. */
@Test void aShipmentThatIsNotTheCallersIsNotFoundBeforeThePaymentIsChecked() throws Exception {
var jdbc=mock(JdbcTemplate.class);UUID id=UUID.randomUUID();var service=new ShipmentService(jdbc,sellerRepo(),mock(ApplicationEventPublisher.class));
owns(jdbc,id,0);
lockExists(jdbc,id);
paid(jdbc,id,0);
var ex=assertThrows(ResponseStatusException.class,()->service.advance("s@example.com",id,OrderTracking.Status.PROCESSING));
assertEquals(HttpStatus.NOT_FOUND,ex.getStatusCode());
assertEquals("Shipment not found.",ex.getReason());
verify(jdbc,never()).query(eq(LOCK),any(RowMapper.class),eq(id));
verify(jdbc,never()).queryForObject(eq(PAID),eq(Integer.class),eq(id));
assertNoUpdates(jdbc);
}

@Test void sellersCannotSetReturnedSoOnlyAnAdminRestocks() throws Exception {
var jdbc=mock(JdbcTemplate.class);UUID id=UUID.randomUUID();var service=new ShipmentService(jdbc,sellerRepo(),mock(ApplicationEventPublisher.class));
var ex=assertThrows(ResponseStatusException.class,()->service.advance("s@example.com",id,OrderTracking.Status.RETURNED));
assertEquals(HttpStatus.BAD_REQUEST,ex.getStatusCode());
assertEquals("Sellers cannot set this status",ex.getReason());
verifyNoInteractions(jdbc);
}

@Test void deliveringACashOrderPublishesPaymentCompletedOnlyWhenThisCallCollectsIt() throws Exception {
var jdbc=mock(JdbcTemplate.class);UUID id=UUID.randomUUID();var events=mock(ApplicationEventPublisher.class);var service=new ShipmentService(jdbc,sellerRepo(),events);
owns(jdbc,id,1);
lockExists(jdbc,id);
paid(jdbc,id,1);
when(jdbc.update(SHIP,"DELIVERED",id,7L,"SHIPPED")).thenReturn(1);
when(jdbc.queryForList("SELECT status FROM seller_shipment WHERE order_id=?",String.class,id)).thenReturn(List.of("DELIVERED"));
when(jdbc.update(contains("gateway='COD' AND status='PENDING'"),eq(id))).thenReturn(1,0);
service.adminAdvance(id,7L,OrderTracking.Status.DELIVERED);
service.adminAdvance(id,7L,OrderTracking.Status.DELIVERED);
verify(events,times(1)).publishEvent(new com.example.EPustok.payment.PaymentCompletedEvent(id));
}

@Test void sellerListExcludesCancelledShipments() throws Exception {
var jdbc=mock(JdbcTemplate.class);var service=new ShipmentService(jdbc,sellerRepo(),mock(ApplicationEventPublisher.class));
service.mine("s@example.com",0);
verify(jdbc).queryForList(contains("s.status<>'CANCELLED'"),eq(7L),eq(0));
}

private static void owns(JdbcTemplate jdbc,UUID id,int count){
when(jdbc.queryForObject(OWN,Integer.class,id,7L)).thenReturn(count);
}

private static void lockExists(JdbcTemplate jdbc,UUID id){
when(jdbc.query(eq(LOCK),any(RowMapper.class),eq(id))).thenReturn(List.of(id));
}

private static void paid(JdbcTemplate jdbc,UUID id,int count){
when(jdbc.queryForObject(PAID,Integer.class,id)).thenReturn(count);
}

private static void assertNoUpdates(JdbcTemplate jdbc){
assertTrue(mockingDetails(jdbc).getInvocations().stream().noneMatch(i->i.getMethod().getName().equals("update")));
}

private static UserRepository sellerRepo() throws Exception {
var user=new User("Seller","s@example.com","hash");
var field=User.class.getDeclaredField("id");field.setAccessible(true);field.set(user,7L);
var users=mock(UserRepository.class);
when(users.findByEmailIgnoreCase("s@example.com")).thenReturn(Optional.of(user));
return users;
}
}
