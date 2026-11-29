package com.example.EPustok.payment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.example.EPustok.support.PostgresIT;
import java.sql.Timestamp;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/** Upgrades a schema holding legacy rows: runs V15 and V16 over data written under earlier versions. */
class MigrationBackfillIT extends PostgresIT {

    @Autowired JdbcConnectionDetails database;

    private final String schema = "legacy_" + UUID.randomUUID().toString().replace("-", "");

    private void migrate(String target) {
        Flyway.configure().dataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword())
                .schemas(schema).defaultSchema(schema).locations("classpath:db/migration").target(target).load().migrate();
    }

    @Test void legacyRowsAreBackfilledOnlyWhereSafe() {
        var source = new SingleConnectionDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword(), true);
        try {
            migrate("9");
            JdbcTemplate db = new JdbcTemplate(source);
            db.execute("SET search_path TO " + schema);

            long buyer = user(db, "buyer");
            long reader = user(db, "reader");
            long shop = user(db, "shop");
            db.update("INSERT INTO seller_profile(id,shop_name,phone,address,status) VALUES (?,'s','1','d','APPROVED')", shop);

            // Pre-V10 used-book purchases: one unambiguous, two ambiguous (two identical listings), one by a seller.
            long unique = listing(db, reader, "Unique", "50.00", "CLOSED");
            listing(db, reader, "Twin", "60.00", "CLOSED");
            listing(db, reader, "Twin", "60.00", "CLOSED");
            listing(db, shop, "Shop used", "70.00", "CLOSED");
            long shared = listing(db, reader, "Shared", "80.00", "CLOSED");
            long unsold = listing(db, reader, "Reopened", "90.00", "AVAILABLE");
            UUID delivered = order(db, buyer, "DELIVERED");
            long uniqueItem = item(db, delivered, reader, "Unique", "50.00");
            long twinItem = item(db, delivered, reader, "Twin", "60.00");
            long shopItem = item(db, delivered, shop, "Shop used", "70.00");
            long sharedFirst = item(db, delivered, reader, "Shared", "80.00");
            long sharedSecond = item(db, order(db, buyer, "PLACED"), reader, "Shared", "80.00");
            long unsoldItem = item(db, delivered, reader, "Reopened", "90.00");
            UUID shipped = order(db, buyer, "SHIPPED");

            // Listings without a positive price, one of them in a cart.
            long noPrice = listing(db, reader, "No price", null, "AVAILABLE");
            long negative = listing(db, reader, "Negative", "-1.00", "AVAILABLE");
            db.update("INSERT INTO resell_cart_item(user_id,listing_id) VALUES (?,?)", buyer, noPrice);

            migrate("11");
            UUID cancelled = order(db, buyer, "CANCELLED");
            // Written after V10, so never matched, even though a listing would fit.
            long lateListing = listing(db, reader, "Late", "40.00", "CLOSED");
            long lateItem = item(db, cancelled, reader, "Late", "40.00");

            migrate("14");
            UUID unpaidNew = order(db, buyer, "PLACED");
            UUID online = order(db, buyer, "PLACED");
            db.update("INSERT INTO payment_payments(order_id,gateway,amount,status,idempotency_key) VALUES (?,'BKASH',10,'PENDING','k-online')", online);

            migrate("16");

            assertPayment(db, delivered, "COD", "COMPLETED");
            assertPayment(db, shipped, "COD", "PENDING");
            assertPayment(db, cancelled, "COD", "FAILED");
            assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM payment_payments WHERE order_id=?", Integer.class, unpaidNew),
                    "an order placed after payments existed is left for its buyer to pay");
            assertEquals("BKASH", db.queryForObject("SELECT payment_method FROM purchase_order WHERE id=?", String.class, online));
            db.update("UPDATE purchase_order SET payment_method='NAGAD' WHERE id=?", unpaidNew);
            assertThrows(DataIntegrityViolationException.class,
                    () -> db.update("UPDATE purchase_order SET payment_method='CASH' WHERE id=?", unpaidNew));

            assertEquals(unique, linked(db, uniqueItem));
            assertNull(linked(db, twinItem));
            assertNull(linked(db, shopItem));
            assertNull(linked(db, sharedFirst));
            assertNull(linked(db, sharedSecond));
            assertNull(linked(db, unsoldItem));
            assertNull(linked(db, lateItem));
            assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM order_item WHERE listing_id IN (?,?,?)", Integer.class,
                    shared, unsold, lateListing));

            for (long id : new long[] {noPrice, negative}) {
                assertEquals("CLOSED", db.queryForObject("SELECT status FROM marketplace_resell_listings WHERE id=?", String.class, id));
                assertThrows(DataIntegrityViolationException.class,
                        () -> db.update("UPDATE marketplace_resell_listings SET status='AVAILABLE' WHERE id=?", id));
            }
            assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM resell_cart_item", Integer.class));
            db.execute("DROP SCHEMA " + schema + " CASCADE");
        } finally {
            source.destroy();
        }
    }

    /** A pending bKash order from before the upgrade must not look overdue once V20 has run. */
    @Test void theExpiryWindowOfExistingOrdersStartsAtTheUpgrade() {
        var source = new SingleConnectionDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword(), true);
        try {
            migrate("19");
            JdbcTemplate db = new JdbcTemplate(source);
            db.execute("SET search_path TO " + schema);
            UUID legacy = order(db, user(db, "buyer"), "PLACED");
            db.update("UPDATE purchase_order SET created_at=now() - INTERVAL '30 days', payment_method='BKASH' WHERE id=?", legacy);
            Timestamp before = db.queryForObject("SELECT clock_timestamp()", Timestamp.class);

            migrate("20");

            Timestamp window = db.queryForObject(
                    "SELECT payment_window_started_at FROM purchase_order WHERE id=?", Timestamp.class, legacy);
            assertFalse(window.before(before), "never earlier than the upgrade");
            db.execute("DROP SCHEMA " + schema + " CASCADE");
        } finally {
            source.destroy();
        }
    }

    private static void assertPayment(JdbcTemplate db, UUID order, String gateway, String status) {
        var row = db.queryForMap("SELECT p.gateway,p.status,p.amount=o.total AS full_amount FROM payment_payments p JOIN purchase_order o ON o.id=p.order_id WHERE o.id=?", order);
        assertEquals(gateway, row.get("gateway"));
        assertEquals(status, row.get("status"));
        assertEquals(true, row.get("full_amount"));
    }

    private static Long linked(JdbcTemplate db, long item) {
        return db.queryForObject("SELECT listing_id FROM order_item WHERE id=?", Long.class, item);
    }

    private static long user(JdbcTemplate db, String name) {
        return db.queryForObject("INSERT INTO identity_users(name,email,password_hash) VALUES (?,?,'x') RETURNING id",
                Long.class, name, name + "@example.com");
    }

    private static long listing(JdbcTemplate db, long owner, String title, String price, String status) {
        return db.queryForObject(
                "INSERT INTO marketplace_resell_listings(user_id,listing_type,title,author,book_condition,price,status) VALUES (?,'RESELL',?,'a','GOOD',CAST(? AS NUMERIC),?) RETURNING id",
                Long.class, owner, title, price, status);
    }

    private static UUID order(JdbcTemplate db, long buyer, String status) {
        UUID id = UUID.randomUUID();
        db.update("INSERT INTO purchase_order(id,buyer_id,recipient_name,phone,address,total,status,request_id) VALUES (?,?,'r','1','d',10,?,?)",
                id, buyer, status, UUID.randomUUID());
        return id;
    }

    private static long item(JdbcTemplate db, UUID order, long seller, String title, String price) {
        return db.queryForObject(
                "INSERT INTO order_item(order_id,seller_id,title,unit_price,quantity) VALUES (?,?,?,CAST(? AS NUMERIC),1) RETURNING id",
                Long.class, order, seller, title, price);
    }
}
