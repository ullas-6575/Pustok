package com.example.EPustok.payment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.example.EPustok.support.PostgresIT;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/** Upgrades a schema holding orders and payments written before V23. */
class RefundMigrationIT extends PostgresIT {

    @Autowired JdbcConnectionDetails database;

    @Test void existingRowsKeepTheirMeaningAndCancelledCommissionsAreMarkedReversed() {
        String schema = "refunds_" + UUID.randomUUID().toString().replace("-", "");
        var source = new SingleConnectionDataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword(), true);
        try {
            migrate(schema, "22");
            JdbcTemplate db = new JdbcTemplate(source);
            db.execute("SET search_path TO " + schema);
            long buyer = user(db, "buyer");
            long cancelledSeller = user(db, "one");
            long liveSeller = user(db, "two");
            UUID cancelled = order(db, buyer, cancelledSeller, "CANCELLED", "FAILED");
            UUID delivered = order(db, buyer, liveSeller, "DELIVERED", "COMPLETED");

            migrate(schema, "23");

            assertEquals(1, db.queryForObject(
                    "SELECT COUNT(*)::integer FROM order_item WHERE commission_reversed_at IS NOT NULL", Integer.class));
            assertEquals(cancelled, db.queryForObject(
                    "SELECT order_id FROM order_item WHERE commission_reversed_at IS NOT NULL", UUID.class));
            assertEquals("0.00,,", db.queryForObject("SELECT refunded_amount::text||','||COALESCE(collected_amount::text,'')"
                    + "||','||COALESCE(transaction_id,'') FROM payment_payments WHERE order_id=?", String.class, delivered));
            db.update("UPDATE seller_shipment SET status='RETURNED' WHERE order_id=?", delivered);
            db.update("UPDATE purchase_order SET status='DELIVERY_FAILED' WHERE id=?", delivered);
            // A pending payment cannot carry a refund, and a REFUNDED one must be refunded in full.
            for (String change : new String[] {"status='PENDING',refunded_amount=1", "status='REFUNDED',refunded_amount=1",
                    "refunded_amount=11", "collected_amount=11", "refunded_amount=-1"}) {
                assertThrows(DataIntegrityViolationException.class,
                        () -> db.update("UPDATE payment_payments SET " + change + " WHERE order_id=?", delivered), change);
            }
            db.execute("DROP SCHEMA " + schema + " CASCADE");
        } finally {
            source.destroy();
        }
    }

    private void migrate(String schema, String target) {
        Flyway.configure().dataSource(database.getJdbcUrl(), database.getUsername(), database.getPassword())
                .schemas(schema).defaultSchema(schema).locations("classpath:db/migration").target(target).load().migrate();
    }

    private static long user(JdbcTemplate db, String name) {
        return db.queryForObject("INSERT INTO identity_users(name,email,password_hash) VALUES (?,?,'x') RETURNING id",
                Long.class, name, name + "@example.com");
    }

    private static UUID order(JdbcTemplate db, long buyer, long seller, String status, String payment) {
        UUID id = UUID.randomUUID();
        db.update("INSERT INTO purchase_order(id,buyer_id,recipient_name,phone,address,total,status,request_id) VALUES (?,?,'r','1','d',10,?,?)",
                id, buyer, status, UUID.randomUUID());
        db.update("INSERT INTO order_item(order_id,seller_id,title,unit_price,quantity,commission_rate,commission_amount) VALUES (?,?,'t',10,1,5,0.50)",
                id, seller);
        db.update("INSERT INTO seller_shipment(order_id,seller_id,status) VALUES (?,?,?)", id, seller, status);
        db.update("INSERT INTO payment_payments(order_id,gateway,amount,status,idempotency_key) VALUES (?,'COD',10,?,?)",
                id, payment, "k-" + id);
        return id;
    }
}
