package com.example.EPustok.payment;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class JdbcPaymentStore implements PaymentStore {
    private final JdbcTemplate jdbc;

    public JdbcPaymentStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static final String ORDER_COLUMNS = "SELECT id,total,status FROM purchase_order WHERE id=? AND buyer_id=?";
    private static final String PAYMENT_COLUMNS = "SELECT order_id,gateway,amount,status,idempotency_key,version,collected_amount,refunded_amount,transaction_id FROM payment_payments ";

    @Override
    public Optional<BuyerOrder> findBuyerOrder(long buyerId, UUID orderId) {
        return jdbc.query(ORDER_COLUMNS, (r, n) -> new BuyerOrder(r.getObject(1, UUID.class), r.getBigDecimal(2), r.getString(3)), orderId, buyerId)
                .stream().findFirst();
    }

    @Override
    public Optional<BuyerOrder> lockBuyerOrder(long buyerId, UUID orderId) {
        return jdbc.query(ORDER_COLUMNS + " FOR UPDATE", (r, n) -> new BuyerOrder(r.getObject(1, UUID.class), r.getBigDecimal(2), r.getString(3)), orderId, buyerId)
                .stream().findFirst();
    }

    @Override
    public Optional<BuyerOrder> lockOrder(UUID orderId) {
        return jdbc.query("SELECT id,total,status FROM purchase_order WHERE id=? FOR UPDATE", (r, n) -> new BuyerOrder(r.getObject(1, UUID.class), r.getBigDecimal(2), r.getString(3)), orderId)
                .stream().findFirst();
    }

    @Override
    public Optional<PaymentRecord> findByIdempotencyKey(String idempotencyKey) {
        return jdbc.query(PAYMENT_COLUMNS + "WHERE idempotency_key=?", JdbcPaymentStore::payment, idempotencyKey)
                .stream().findFirst();
    }

    @Override
    public Optional<PaymentRecord> findByOrder(UUID orderId) {
        return jdbc.query(PAYMENT_COLUMNS + "WHERE order_id=?", JdbcPaymentStore::payment, orderId)
                .stream().findFirst();
    }

    @Override
    public void insert(PaymentRecord p) {
        jdbc.update("INSERT INTO payment_payments(order_id,gateway,amount,status,idempotency_key,transaction_id) VALUES (?,?,?,?,?,?)",
                p.orderId(), p.gateway(), p.amount(), p.status().name(), p.idempotencyKey(), p.transactionId());
    }

    @Override
    public boolean replaceFailed(UUID orderId, PaymentRecord p) {
        return jdbc.update(
                "UPDATE payment_payments SET gateway=?,amount=?,status=?,idempotency_key=?,transaction_id=?,version=version+1 WHERE order_id=? AND status='FAILED'",
                p.gateway(), p.amount(), p.status().name(), p.idempotencyKey(), p.transactionId(), orderId) == 1;
    }

    @Override
    public boolean markOrderProcessing(UUID orderId) {
        return jdbc.update("UPDATE purchase_order SET status='PROCESSING' WHERE id=? AND status='PLACED'", orderId) == 1;
    }

    @Override
    public boolean settlePending(UUID orderId, PaymentStatus result, long version) {
        return jdbc.update(
                "UPDATE payment_payments SET status=?,version=version+1 WHERE order_id=? AND status='PENDING' AND version=?",
                result.name(), orderId, version) == 1;
    }

    @Override
    public void recordAttempt(UUID orderId, String gateway) {
        jdbc.update("UPDATE purchase_order SET payment_method=?,payment_window_started_at=CURRENT_TIMESTAMP WHERE id=?",
                gateway, orderId);
    }

    @Override
    public void saveTransaction(UUID orderId, String transactionId) {
        jdbc.update("UPDATE payment_payments SET transaction_id=? WHERE order_id=?", transactionId, orderId);
    }

    @Override
    public Optional<GatewayCallback.Outcome> findCallback(UUID orderId, long attempt) {
        return jdbc.query("SELECT outcome FROM payment_gateway_callbacks WHERE order_id=? AND attempt=?",
                (r, n) -> GatewayCallback.Outcome.valueOf(r.getString(1)), orderId, attempt).stream().findFirst();
    }

    @Override
    public void insertCallback(UUID orderId, GatewayCallback c) {
        jdbc.update("INSERT INTO payment_gateway_callbacks(order_id,attempt,gateway,outcome,transaction_id) VALUES (?,?,?,?,?)",
                orderId, c.attempt(), c.gateway(), c.outcome().name(), c.transactionId());
    }

    @Override
    public Optional<Refund> findRefund(UUID orderId, long sellerId) {
        return jdbc.query("SELECT amount,gateway,method,gateway_reference,reason,requested_by FROM payment_refunds WHERE order_id=? AND seller_id=?",
                (r, n) -> new Refund(orderId, sellerId, r.getBigDecimal(1), r.getString(2),
                        Refund.Method.valueOf(r.getString(3)), r.getString(4), r.getString(5), r.getLong(6)),
                orderId, sellerId).stream().findFirst();
    }

    @Override
    public void insertRefund(Refund f) {
        jdbc.update("INSERT INTO payment_refunds(order_id,seller_id,amount,gateway,method,gateway_reference,reason,requested_by) VALUES (?,?,?,?,?,?,?,?)",
                f.orderId(), f.sellerId(), f.amount(), f.gateway(), f.method().name(), f.gatewayReference(), f.reason(),
                f.requestedBy());
    }

    @Override
    public boolean addRefunded(UUID orderId, BigDecimal amount) {
        return jdbc.update(
                "UPDATE payment_payments SET status=CASE WHEN refunded_amount+?=COALESCE(collected_amount,amount) THEN 'REFUNDED' ELSE status END,"
                        + "refunded_amount=refunded_amount+?,version=version+1 "
                        + "WHERE order_id=? AND status='COMPLETED' AND refunded_amount+?<=COALESCE(collected_amount,amount)",
                amount, amount, orderId, amount) == 1;
    }

    private static PaymentRecord payment(java.sql.ResultSet r, int n) throws java.sql.SQLException {
        return new PaymentRecord(r.getObject(1, UUID.class), r.getString(2), r.getBigDecimal(3),
                PaymentStatus.valueOf(r.getString(4)), r.getString(5), r.getLong(6), r.getBigDecimal(7),
                r.getBigDecimal(8), r.getString(9));
    }
}
