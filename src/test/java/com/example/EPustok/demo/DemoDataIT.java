package com.example.EPustok.demo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.EPustok.notification.NotificationDispatcher;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * The demo seed on a real, empty PostgreSQL of its own, so its rows cannot disturb other integration tests. The
 * seeder runs once while the context starts; running it again is what a restart does.
 */
@SpringBootTest(properties = {
        "JWT_SECRET=NcGBobrtXXMal+63hf+B9s0jaGbJ4JTyeT1+ZKP4mwc=",
        "payment.mock-enabled=true", "payment.bkash-enabled=true", "payment.nagad-enabled=true"})
@ActiveProfiles({"test", "demo"})
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class DemoDataIT {

    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(DockerImageName.parse("postgres:16"));

    static {
        POSTGRES.start();
    }

    private static final List<String> TABLES = List.of("identity_users", "identity_user_roles", "seller_profile", "category", "book",
            "marketplace_resell_listings", "marketplace_exchange_offers", "exchange_conversation",
            "exchange_chat_message", "cart_item", "resell_cart_item", "purchase_order", "order_item",
            "seller_shipment", "payment_payments", "payment_refunds", "payment_gateway_callbacks",
            "notification_notifications");

    @Autowired JdbcTemplate jdbc;
    @Autowired DemoDataSeeder seeder;
    @Autowired AuthenticationManager authentication;
    @Autowired NotificationDispatcher notifications;

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    private Set<String> values(String sql) {
        return Set.copyOf(jdbc.queryForList(sql, String.class));
    }

    private Map<String, Integer> tableCounts() {
        Map<String, Integer> counts = new LinkedHashMap<>();
        TABLES.forEach(table -> counts.put(table, count("SELECT COUNT(*) FROM " + table)));
        return counts;
    }

    private void assertNone(String problem, String sql) {
        assertEquals(List.of(), jdbc.queryForList(sql), problem);
    }

    @Test @Order(1) void everyModuleHasData() {
        System.out.println("Demo seed row counts: " + tableCounts());
        assertEquals(15, count("SELECT COUNT(*) FROM identity_users"));
        assertEquals(1, count("SELECT COUNT(*) FROM identity_user_roles WHERE role_name='ADMIN'"));
        assertEquals(4, count("SELECT COUNT(*) FROM identity_user_roles WHERE role_name='MERCHANT'"));
        assertEquals(14, count("SELECT COUNT(*) FROM identity_user_roles WHERE role_name='BUYER'"));
        assertNone("the admin holds no other role; every other account is a buyer",
                "SELECT u.id FROM identity_users u WHERE (SELECT string_agg(r.role_name, ',' ORDER BY r.role_name) "
                        + "FROM identity_user_roles r WHERE r.user_id=u.id) NOT IN ('ADMIN','BUYER','BUYER,MERCHANT') "
                        + "OR NOT EXISTS(SELECT 1 FROM identity_user_roles r WHERE r.user_id=u.id)");
        assertEquals(1, count("SELECT COUNT(*) FROM identity_users WHERE NOT enabled"));
        assertEquals(4, count("SELECT COUNT(*) FROM seller_profile WHERE status='APPROVED'"));
        assertEquals(2, count("SELECT COUNT(*) FROM seller_profile WHERE status='PENDING'"));
        assertEquals(1, count("SELECT COUNT(*) FROM seller_profile WHERE status='REJECTED'"));
        assertEquals(DemoData.CATEGORIES.size(), count("SELECT COUNT(*) FROM category"));
        assertEquals(DemoData.BOOKS.size(), count("SELECT COUNT(*) FROM book"));
        assertTrue(count("SELECT COUNT(*) FROM book") >= 30);
        assertTrue(count("SELECT COUNT(*) FROM book WHERE stock=0") >= 3);
        assertTrue(count("SELECT COUNT(*) FROM marketplace_resell_listings l JOIN identity_users u ON u.id=l.user_id "
                + "WHERE listing_type='RESELL' AND status='AVAILABLE' AND u.enabled") > 12, "a second page of resell");
        assertEquals(Set.of("PROPOSED", "ACCEPTED", "REJECTED", "WITHDRAWN"),
                values("SELECT status FROM marketplace_exchange_offers"));
        assertTrue(count("SELECT COUNT(*) FROM exchange_conversation") >= 4);
        assertTrue(count("SELECT COUNT(*) FROM exchange_chat_message") >= 10);
        assertTrue(count("SELECT COUNT(*) FROM cart_item") >= 4);
        assertTrue(count("SELECT COUNT(*) FROM resell_cart_item") >= 2);
        Set<String> states = Set.of("PLACED", "PROCESSING", "SHIPPED", "DELIVERY_FAILED", "DELIVERED", "RETURNED",
                "CANCELLED");
        assertEquals(states, values("SELECT status FROM purchase_order"));
        assertEquals(states, values("SELECT status FROM seller_shipment"));
        assertEquals(Set.of("PENDING", "COMPLETED", "FAILED", "REFUNDED"), values("SELECT status FROM payment_payments"));
        assertEquals(Set.of("COD", "MOCK", "BKASH", "NAGAD"), values("SELECT gateway FROM payment_payments"));
        assertTrue(count("SELECT COUNT(*) FROM (SELECT order_id FROM seller_shipment GROUP BY order_id "
                + "HAVING COUNT(*)>1) m") >= 3, "multi-seller orders");
        assertTrue(count("SELECT COUNT(*) FROM order_item WHERE commission_amount>0") >= 3);
        assertTrue(count("SELECT COUNT(*) FROM notification_notifications WHERE read_at IS NULL") > 0);
        assertTrue(count("SELECT COUNT(*) FROM notification_notifications WHERE read_at IS NOT NULL") > 0);
        assertEquals(Set.of("ORDER_PLACED", "SALE_RECEIVED", "PAYMENT_COMPLETED", "SALE_PAID", "EXCHANGE_ACCEPTED",
                        "DELIVERY_FAILED", "SALE_DELIVERY_FAILED", "SHIPMENT_RETURNED", "SALE_RETURNED", "REFUND_ISSUED",
                        "SALE_REFUNDED"),
                values("SELECT type FROM notification_notifications"));
    }

    @Test @Order(2) void ordersPaymentsShipmentsAndStockAreConsistent() {
        assertEquals(19, count("SELECT COUNT(*) FROM purchase_order"));
        assertEquals(2, count("SELECT COUNT(DISTINCT order_id) FROM payment_refunds"));
        assertEquals(1, count("SELECT COUNT(*) FROM payment_payments WHERE status='COMPLETED' AND refunded_amount>0"),
                "one partly refunded payment");
        assertEquals(1, count("SELECT COUNT(*) FROM payment_gateway_callbacks WHERE outcome='SUCCESS'"));
        assertEquals(1, count("SELECT COUNT(*) FROM payment_refunds WHERE gateway='BKASH' AND method='GATEWAY'"));
        // Stock: what was seeded equals what is left plus what shipments not cancelled or returned hold.
        for (var seeded : DemoData.BOOKS) {
            int held = count("SELECT COALESCE(SUM(i.quantity),0)::integer FROM order_item i JOIN seller_shipment s "
                    + "ON s.order_id=i.order_id AND s.seller_id=i.seller_id JOIN book b ON b.id=i.book_id "
                    + "WHERE b.title=? AND s.status NOT IN ('CANCELLED','RETURNED')", seeded.title());
            int left = count("SELECT stock FROM book WHERE title=?", seeded.title());
            assertEquals(seeded.stock(), left + held, seeded.title());
        }
        assertNone("order total differs from its lines",
                "SELECT o.id FROM purchase_order o JOIN order_item i ON i.order_id=o.id GROUP BY o.id "
                        + "HAVING o.total<>SUM(i.unit_price*i.quantity)");
        assertNone("shipments differ from the sellers of the lines",
                "(SELECT order_id,seller_id FROM order_item EXCEPT SELECT order_id,seller_id FROM seller_shipment) "
                        + "UNION ALL (SELECT order_id,seller_id FROM seller_shipment EXCEPT SELECT order_id,seller_id FROM order_item)");
        assertNone("every order has exactly one payment of its total, by its payment method",
                "SELECT o.id FROM purchase_order o LEFT JOIN payment_payments p ON p.order_id=o.id "
                        + "WHERE p.id IS NULL OR p.amount<>o.total OR p.gateway<>o.payment_method");
        assertNone("a cancelled order has only cancelled shipments and a failed or refunded payment",
                "SELECT o.id FROM purchase_order o JOIN payment_payments p ON p.order_id=o.id JOIN seller_shipment s "
                        + "ON s.order_id=o.id WHERE o.status='CANCELLED' AND (s.status<>'CANCELLED' "
                        + "OR p.status NOT IN ('FAILED','REFUNDED'))");
        assertNone("a delivered order is paid",
                "SELECT o.id FROM purchase_order o JOIN payment_payments p ON p.order_id=o.id "
                        + "WHERE o.status='DELIVERED' AND p.status<>'COMPLETED'");
        assertNone("nothing was collected for a returned cash order",
                "SELECT o.id FROM purchase_order o JOIN payment_payments p ON p.order_id=o.id "
                        + "WHERE o.status='RETURNED' AND p.gateway='COD' AND p.status<>'FAILED'");
        assertNone("the refunded amount is the sum of the refunds",
                "SELECT p.order_id FROM payment_payments p LEFT JOIN payment_refunds r ON r.order_id=p.order_id "
                        + "GROUP BY p.order_id,p.refunded_amount HAVING p.refunded_amount<>COALESCE(SUM(r.amount),0)");
        assertNone("only paid or cash on delivery orders are fulfilled",
                "SELECT s.order_id FROM seller_shipment s JOIN payment_payments p ON p.order_id=s.order_id "
                        + "WHERE s.status IN ('PROCESSING','SHIPPED','DELIVERED') AND p.status<>'COMPLETED' AND p.gateway<>'COD'");
        // The least advanced open shipment, a paid order never showing PLACED; once none is open: failed delivery,
        // then delivered, then returned, then cancelled.
        assertNone("order status does not follow its shipments", """
                SELECT o.id FROM purchase_order o JOIN (
                  SELECT order_id,
                    MIN(CASE status WHEN 'PLACED' THEN 0 WHEN 'PROCESSING' THEN 1 WHEN 'SHIPPED' THEN 2 END) AS lowest,
                    BOOL_OR(status='DELIVERY_FAILED') AS failed, BOOL_OR(status='DELIVERED') AS delivered,
                    BOOL_OR(status='RETURNED') AS returned
                  FROM seller_shipment GROUP BY order_id) s ON s.order_id=o.id
                JOIN payment_payments p ON p.order_id=o.id
                WHERE o.status <> CASE
                  WHEN s.lowest=0 AND p.status IN ('COMPLETED','REFUNDED') THEN 'PROCESSING'
                  WHEN s.lowest IS NOT NULL THEN (ARRAY['PLACED','PROCESSING','SHIPPED'])[s.lowest+1]
                  WHEN s.failed THEN 'DELIVERY_FAILED' WHEN s.delivered THEN 'DELIVERED'
                  WHEN s.returned THEN 'RETURNED' ELSE 'CANCELLED' END""");
        String sale = "SELECT l.id FROM marketplace_resell_listings l JOIN order_item i ON i.listing_id=l.id "
                + "JOIN seller_shipment s ON s.order_id=i.order_id AND s.seller_id=i.seller_id ";
        assertNone("a used book in a live sale is closed",
                sale + "WHERE s.status NOT IN ('CANCELLED','RETURNED') AND l.status<>'CLOSED'");
        assertNone("a used book of a cancelled or returned sale is available again",
                sale + "WHERE s.status IN ('CANCELLED','RETURNED') AND l.status<>'AVAILABLE'");
        assertNone("commission is reversed exactly for cancelled, returned and refunded sales",
                "SELECT i.id FROM order_item i JOIN seller_shipment s ON s.order_id=i.order_id AND s.seller_id=i.seller_id "
                        + "WHERE i.commission_amount IS NOT NULL AND (i.commission_reversed_at IS NOT NULL) <> "
                        + "(s.status IN ('CANCELLED','RETURNED') OR EXISTS(SELECT 1 FROM payment_refunds r "
                        + "WHERE r.order_id=s.order_id AND r.seller_id=s.seller_id))");
        assertNone("used-book lines carry a commission, new books none",
                "SELECT id FROM order_item WHERE (listing_id IS NULL)<>(commission_amount IS NULL) "
                        + "OR commission_amount<>ROUND(unit_price*commission_rate/100,2)");
    }

    @Test @Order(3) void marketCartAndChatRulesHold() {
        assertNone("an accepted offer leaves its listing closed with no open offer",
                "SELECT o.id FROM marketplace_exchange_offers o JOIN marketplace_resell_listings l ON l.id=o.listing_id "
                        + "WHERE o.status='ACCEPTED' AND (l.status<>'CLOSED' OR EXISTS(SELECT 1 FROM marketplace_exchange_offers x "
                        + "WHERE x.listing_id=l.id AND x.status='PROPOSED'))");
        assertNone("open offers are only on open listings",
                "SELECT o.id FROM marketplace_exchange_offers o JOIN marketplace_resell_listings l ON l.id=o.listing_id "
                        + "WHERE o.status='PROPOSED' AND l.status<>'AVAILABLE'");
        assertNone("messages come from a participant",
                "SELECT m.id FROM exchange_chat_message m JOIN exchange_conversation c ON c.id=m.conversation_id "
                        + "WHERE m.sender_id NOT IN (c.owner_id,c.offerer_id)");
        assertNone("carts hold buyable books",
                "SELECT c.book_id FROM cart_item c JOIN book b ON b.id=c.book_id WHERE c.quantity>b.stock OR c.user_id=b.seller_id");
        assertNone("carts hold available used books of someone else",
                "SELECT c.listing_id FROM resell_cart_item c JOIN marketplace_resell_listings l ON l.id=c.listing_id "
                        + "WHERE l.status<>'AVAILABLE' OR c.user_id=l.user_id");
    }

    @Test @Order(4) void everyDemoAccountCanSignInWithTheDocumentedPasswordExceptTheDisabledOne() {
        for (String email : jdbc.queryForList("SELECT email FROM identity_users", String.class)) {
            var token = new UsernamePasswordAuthenticationToken(email, DemoData.DEFAULT_PASSWORD);
            if (email.equals(DemoData.DISABLED.email())) {
                assertThrows(DisabledException.class, () -> authentication.authenticate(token));
            } else {
                assertTrue(authentication.authenticate(token).isAuthenticated(), email);
            }
        }
    }

    @Test @Order(5) void runningItAgainWritesNothing() throws Exception {
        assertTrue(notifications.awaitIdle(Duration.ofSeconds(30)));
        var before = tableCounts();
        var stock = jdbc.queryForList("SELECT id,stock,version FROM book ORDER BY id");
        var read = count("SELECT COUNT(*) FROM notification_notifications WHERE read_at IS NOT NULL");

        seeder.run(new DefaultApplicationArguments());

        assertTrue(notifications.awaitIdle(Duration.ofSeconds(30)));
        assertEquals(before, tableCounts());
        assertEquals(stock, jdbc.queryForList("SELECT id,stock,version FROM book ORDER BY id"));
        assertEquals(read, count("SELECT COUNT(*) FROM notification_notifications WHERE read_at IS NOT NULL"));
    }

    /** A failure late in the seed rolls everything back, and the next start seeds completely. */
    @Test @Order(6) void aFailedSeedLeavesNothingBehind() throws Exception {
        var complete = tableCounts();
        jdbc.execute("TRUNCATE identity_users, category CASCADE");
        jdbc.execute("CREATE FUNCTION demo_test_fail() RETURNS trigger AS $$ BEGIN RAISE EXCEPTION 'forced failure'; "
                + "END; $$ LANGUAGE plpgsql");
        jdbc.execute("CREATE TRIGGER demo_test_fail BEFORE INSERT ON payment_payments FOR EACH ROW "
                + "WHEN (NEW.gateway='NAGAD') EXECUTE FUNCTION demo_test_fail()");
        try {
            assertThrows(RuntimeException.class, () -> seeder.run(new DefaultApplicationArguments()));
            assertTrue(notifications.awaitIdle(Duration.ofSeconds(30)));
            tableCounts().forEach((table, rows) -> assertEquals(0, rows, table));
        } finally {
            jdbc.execute("DROP TRIGGER demo_test_fail ON payment_payments");
            jdbc.execute("DROP FUNCTION demo_test_fail()");
        }

        seeder.run(new DefaultApplicationArguments());

        assertTrue(notifications.awaitIdle(Duration.ofSeconds(30)));
        assertEquals(complete, tableCounts());
    }
}
