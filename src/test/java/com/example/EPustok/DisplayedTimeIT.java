package com.example.EPustok;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.example.EPustok.support.WebIT;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Every page that shows a time shows it in the default zone (Asia/Dhaka) with its offset, read from real PostgreSQL
 * through both TIMESTAMPTZ columns (JdbcTemplate) and the chat's TIMESTAMP column (JPA). The stored values are not
 * changed.
 */
class DisplayedTimeIT extends WebIT {

    @Test void orderPagesShowEveryTimeInTheConfiguredZone() throws Exception {
        Person buyer = buyer();
        Person seller = seller();
        Person admin = admin();
        long book = book(seller, unique("book"), "100.00", 5);
        UUID order = UUID.randomUUID();
        jdbc.update("INSERT INTO purchase_order(id,buyer_id,recipient_name,phone,address,total,request_id,status,created_at) "
                + "VALUES (?,?,'R','0','D',100,?,'RETURNED',TIMESTAMPTZ '2026-01-15 20:30:00+00')",
                order, buyer.id(), UUID.randomUUID());
        jdbc.update("INSERT INTO seller_shipment(order_id,seller_id,status,delivery_failed_at,returned_at) VALUES "
                + "(?,?,'RETURNED',TIMESTAMPTZ '2026-01-16 19:05:00+00',TIMESTAMPTZ '2026-01-17 18:45:00+00')",
                order, seller.id());
        jdbc.update("INSERT INTO order_item(order_id,book_id,seller_id,title,unit_price,quantity) VALUES (?,?,?,'t',100,1)",
                order, book, seller.id());
        jdbc.update("INSERT INTO payment_refunds(order_id,seller_id,amount,gateway,method,reason,requested_by,created_at) "
                + "VALUES (?,?,100,'COD','MANUAL','why',?,TIMESTAMPTZ '2026-01-18 00:00:00+00')",
                order, seller.id(), admin.id());

        // Admins see the newest orders first and other tests add newer ones, so only the buyer's list is checked.
        assertTrue(page(buyer, "/buyer/orders").contains("16 Jan 2026, 02:30 UTC+06:00"));
        for (String html : new String[] {page(buyer, "/buyer/orders/" + order), page(admin, "/admin/orders/" + order),
                page(seller, "/seller/orders")}) {
            assertTrue(html.contains("17 Jan 2026, 01:05 UTC+06:00"), "delivery failed");
            assertTrue(html.contains("18 Jan 2026, 00:45 UTC+06:00"), "returned");
            assertTrue(html.contains("18 Jan 2026, 06:00 UTC+06:00"), "refunded");
        }
        assertEquals("2026-01-15 20:30:00", text(
                "SELECT to_char(created_at AT TIME ZONE 'UTC','YYYY-MM-DD HH24:MI:SS') FROM purchase_order WHERE id=?",
                order));
    }

    @Test void notificationsShowTheConfiguredZoneWhileTheApiStaysInUtc() throws Exception {
        Person buyer = buyer();
        jdbc.update("INSERT INTO notification_notifications(user_id,type,reference,title,message,created_at) VALUES "
                + "(?,'ORDER_PLACED',?,'Title','Message',TIMESTAMPTZ '2026-01-15 20:30:00+00')",
                buyer.id(), UUID.randomUUID().toString());

        assertTrue(page(buyer, "/notifications").contains("16 Jan 2026, 02:30 UTC+06:00"));
        String json = mvc.perform(get("/api/notifications").with(signedIn(buyer))).andReturn().getResponse()
                .getContentAsString();
        assertTrue(json.contains("\"createdAt\":\"2026-01-15T20:30:00Z\""), json);
    }

    @Test void chatShowsAStoredUtcTimeInTheConfiguredZoneOnThePageAndInTheHistory() throws Exception {
        Person owner = buyer();
        Person offerer = buyer();
        long conversation = jdbc.queryForObject(
                "INSERT INTO exchange_conversation(listing_id,owner_id,offerer_id) VALUES (?,?,?) RETURNING id",
                Long.class, exchange(owner, unique("swap")), owner.id(), offerer.id());
        // The column has no zone; the application writes and reads it as UTC.
        jdbc.update("INSERT INTO exchange_chat_message(conversation_id,sender_id,content,sent_at) VALUES "
                + "(?,?,'Hello',TIMESTAMP '2026-01-15 20:30:00')", conversation, offerer.id());

        assertTrue(page(owner, "/chat/" + conversation).contains("class=\"msg-time\">02:30 UTC+06:00<"));
        String json = mvc.perform(get("/chat/" + conversation + "/messages").with(signedIn(owner))).andReturn()
                .getResponse().getContentAsString();
        assertTrue(json.contains("\"sentAt\":\"2026-01-15T20:30:00Z\""), json);
        assertTrue(json.contains("\"sentTime\":\"02:30 UTC+06:00\""), json);
    }
}
