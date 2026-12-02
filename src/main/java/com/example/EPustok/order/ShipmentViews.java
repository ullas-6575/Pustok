package com.example.EPustok.order;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * One row per seller shipment of an order, for the order pages: status, value, books, failed delivery, return and
 * refund. The refund columns are null without a refund. The caller has checked who may see the order.
 */
final class ShipmentViews {
    private ShipmentViews() {}

    private static final String SQL =
            "SELECT s.seller_id,s.status,s.delivery_failed_at,s.delivery_failure_reason,s.returned_at,"
            + "(SELECT SUM(i.unit_price*i.quantity) FROM order_item i WHERE i.order_id=s.order_id AND i.seller_id=s.seller_id) AS amount,"
            + "(SELECT string_agg(i.title,', ' ORDER BY i.id) FROM order_item i WHERE i.order_id=s.order_id AND i.seller_id=s.seller_id) AS titles,"
            + "r.amount AS refund_amount,r.method AS refund_method,r.reason AS refund_reason,r.created_at AS refunded_at,"
            + "r.gateway_reference AS refund_reference,%s AS refunded_by "
            + "FROM seller_shipment s LEFT JOIN payment_refunds r ON r.order_id=s.order_id AND r.seller_id=s.seller_id %s"
            + "WHERE s.order_id=? ORDER BY s.seller_id";

    /** For the buyer: no staff names. */
    static List<Map<String, Object>> forBuyer(JdbcTemplate jdbc, UUID order) {
        return jdbc.queryForList(String.format(SQL, "CAST(NULL AS VARCHAR)", ""), order);
    }

    /** For an admin: also who recorded each refund. */
    static List<Map<String, Object>> forAdmin(JdbcTemplate jdbc, UUID order) {
        return jdbc.queryForList(String.format(SQL, "u.name || ' (account ' || u.id || ')'",
                "LEFT JOIN identity_users u ON u.id=r.requested_by "), order);
    }
}
