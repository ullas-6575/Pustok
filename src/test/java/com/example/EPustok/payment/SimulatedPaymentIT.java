package com.example.EPustok.payment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.example.EPustok.notification.NotificationDispatcher;
import com.example.EPustok.order.CheckoutService;
import com.example.EPustok.order.OrderRefunds;
import com.example.EPustok.order.OrderTracking;
import com.example.EPustok.support.WebIT;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.server.ResponseStatusException;

/** The simulated bKash/Nagad page and its signed callback, end to end on real PostgreSQL. */
@TestPropertySource(properties = {"payment.bkash-enabled=true", "payment.nagad-enabled=true"})
class SimulatedPaymentIT extends WebIT {

    @Autowired CheckoutService checkout;
    @Autowired PaymentService payments;
    @Autowired OrderTracking tracking;
    @Autowired OrderRefunds refunds;
    @Autowired NotificationDispatcher dispatcher;

    private record Placed(Person buyer, UUID id) {}

    private Placed placed(String gateway) {
        Person buyer = buyer();
        cartBook(buyer, book(seller(), unique("book"), "125.50", 5), 2);
        UUID id = as(buyer, () -> checkout.place(buyer.email(), "Recipient", "01234567890", "Dhaka", UUID.randomUUID(),
                null, gateway).orderId());
        run(buyer, () -> payments.pay(buyer.email(), id, gateway, UUID.randomUUID().toString(), null));
        return new Placed(buyer, id);
    }

    private Map<String, String> fields(Placed p, String outcome) {
        return as(p.buyer(), () -> payments.simulatedCheckout(p.buyer().email(), p.id())).orElseThrow().outcomes()
                .stream().filter(o -> o.outcome().name().equals(outcome)).findFirst().orElseThrow().fields();
    }

    private String callback(Person who, UUID order, Map<String, String> fields) throws Exception {
        var request = form(who, "/buyer/orders/{id}/payment/callback", order);
        fields.forEach(request::param);
        var result = mvc.perform(request).andReturn();
        assertEquals("/buyer/orders/" + order, result.getResponse().getRedirectedUrl());
        return String.valueOf(result.getFlashMap().get("message"));
    }

    private String payment(Placed p, String column) {
        return text("SELECT " + column + "::text FROM payment_payments WHERE order_id=?", p.id());
    }

    private String orderStatus(Placed p) {
        return text("SELECT status FROM purchase_order WHERE id=?", p.id());
    }

    private int callbacks(Placed p) {
        return jdbc.queryForObject("SELECT COUNT(*)::integer FROM payment_gateway_callbacks WHERE order_id=?",
                Integer.class, p.id());
    }

    @Test void checkoutGoesToALabelledPageWhoseSignedSuccessFormPaysTheOrderOnce() throws Exception {
        Person buyer = buyer();
        cartBook(buyer, book(seller(), unique("book"), "80.00", 3), 1);

        String redirect = mvc.perform(form(buyer, "/buyer/checkout").param("name", "Recipient")
                .param("phone", "01234567890").param("address", "Dhaka").param("gateway", "BKASH"))
                .andReturn().getResponse().getRedirectedUrl();

        UUID id = UUID.fromString(text("SELECT id::text FROM purchase_order WHERE buyer_id=?", buyer.id()));
        Placed p = new Placed(buyer, id);
        assertEquals("/buyer/orders/" + id + "/sandbox-payment", redirect);
        String html = page(buyer, redirect);
        assertTrue(html.contains("SIMULATED payment page"));
        assertTrue(html.contains("This is not bKash"));
        assertTrue(html.contains("no money moves"));
        assertTrue(page(buyer, "/buyer/orders/" + id).contains("Continue to simulated payment"));

        // Post exactly what the rendered success form holds.
        Map<String, String> posted = new LinkedHashMap<>();
        String successForm = Pattern.compile("<form.*?</form>", Pattern.DOTALL).matcher(html).results()
                .map(r -> r.group()).filter(f -> f.contains("Simulate successful payment")).findFirst().orElseThrow();
        Matcher inputs = Pattern.compile("<input type=\"hidden\" name=\"(\\w+)\" value=\"([^\"]*)\"").matcher(successForm);
        while (inputs.find()) {
            posted.put(inputs.group(1), inputs.group(2));
        }
        posted.remove("_csrf");

        String message = callback(buyer, id, posted);

        assertTrue(message.startsWith("Simulated payment completed"), message);
        assertEquals("COMPLETED", payment(p, "status"));
        assertTrue(payment(p, "transaction_id").startsWith("SIM-BKASH-"));
        assertEquals("PROCESSING", orderStatus(p));
        String version = payment(p, "version");

        // Replaying it, or turning it into a failure, changes nothing.
        assertTrue(callback(buyer, id, posted).contains("already received"));
        assertEquals(version, payment(p, "version"));
        assertEquals(1, callbacks(p));
        assertTrue(dispatcher.awaitIdle(Duration.ofSeconds(20)));
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*)::integer FROM notification_notifications "
                + "WHERE user_id=? AND type='PAYMENT_COMPLETED'", Integer.class, buyer.id()));
        assertEquals("/buyer/orders/" + id, mvc.perform(get("/buyer/orders/{id}/sandbox-payment", id).with(signedIn(buyer)))
                .andReturn().getResponse().getRedirectedUrl(), "nothing left to pay");
    }

    @Test void anyAlteredFieldIsRejectedAndNothingChanges() throws Exception {
        Placed p = placed("BKASH");
        Placed other = placed("BKASH");
        Map<String, String> good = fields(p, "FAILURE");
        Map<String, String> changes = Map.of("amount", "1.00", "outcome", "SUCCESS", "attempt", "1", "gateway", "NAGAD",
                "transactionId", "SIM-BKASH-forged", "expires", "99999999999", "signature", "AAAA");
        for (var change : changes.entrySet()) {
            Map<String, String> forged = new LinkedHashMap<>(good);
            forged.put(change.getKey(), change.getValue());
            assertTrue(callback(p.buyer(), p.id(), forged).contains("not valid or has expired"), change.getKey());
            Map<String, String> missing = new LinkedHashMap<>(good);
            missing.remove(change.getKey());
            assertTrue(callback(p.buyer(), p.id(), missing).contains("not valid or has expired"), change.getKey());
        }
        // Signed for another order.
        assertTrue(callback(p.buyer(), p.id(), fields(other, "SUCCESS")).contains("not valid or has expired"));
        assertEquals("PENDING", payment(p, "status"));
        assertEquals("PENDING", payment(other, "status"));
        assertEquals(0, callbacks(p));
    }

    @Test void theCallbackNeedsTheOrdersSignedInBuyerAndTheCsrfToken() throws Exception {
        Placed p = placed("NAGAD");
        Map<String, String> success = fields(p, "SUCCESS");
        for (Person other : new Person[] {buyer(), seller()}) {
            var request = form(other, "/buyer/orders/{id}/payment/callback", p.id());
            success.forEach(request::param);
            assertEquals(404, mvc.perform(request).andReturn().getResponse().getStatus());
            assertEquals(404, mvc.perform(get("/buyer/orders/{id}/sandbox-payment", p.id()).with(signedIn(other)))
                    .andReturn().getResponse().getStatus());
        }
        var asAdmin = form(admin(), "/buyer/orders/{id}/payment/callback", p.id());
        success.forEach(asAdmin::param);
        assertEquals(403, mvc.perform(asAdmin).andReturn().getResponse().getStatus());
        var noToken = post("/buyer/orders/{id}/payment/callback", p.id()).with(signedIn(p.buyer()));
        success.forEach(noToken::param);
        assertEquals(403, mvc.perform(noToken).andReturn().getResponse().getStatus());
        var anonymous = post("/buyer/orders/{id}/payment/callback", p.id())
                .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf());
        success.forEach(anonymous::param);
        assertEquals("/signin", mvc.perform(anonymous).andReturn().getResponse().getRedirectedUrl());
        assertEquals("PENDING", payment(p, "status"));
    }

    @Test void failureAndCancelAllowARetryAndAnOldAttemptCannotCompleteIt() throws Exception {
        Placed p = placed("BKASH");
        Map<String, String> oldSuccess = fields(p, "SUCCESS");
        assertTrue(callback(p.buyer(), p.id(), fields(p, "FAILURE")).contains("failed"));
        assertEquals("FAILED", payment(p, "status"));
        assertEquals("PLACED", orderStatus(p));
        assertTrue(callback(p.buyer(), p.id(), oldSuccess).contains("different result"));

        var retry = mvc.perform(form(p.buyer(), "/buyer/orders/{id}/pay", p.id()).param("gateway", "NAGAD")
                .param("idempotencyKey", UUID.randomUUID().toString())).andReturn();
        assertEquals("/buyer/orders/" + p.id() + "/sandbox-payment", retry.getResponse().getRedirectedUrl());
        assertTrue(callback(p.buyer(), p.id(), oldSuccess).contains("different result"));
        assertTrue(callback(p.buyer(), p.id(), fields(p, "CANCEL")).contains("cancelled"));
        assertEquals("FAILED", payment(p, "status"));

        run(p.buyer(), () -> payments.pay(p.buyer().email(), p.id(), "BKASH", UUID.randomUUID().toString(), null));
        callback(p.buyer(), p.id(), fields(p, "SUCCESS"));
        assertEquals("COMPLETED", payment(p, "status"));
        assertEquals(3, callbacks(p));
    }

    @Test void aSuccessArrivingAfterTheOrderClosedOrWasSettledByHandIsRefused() throws Exception {
        Placed cancelled = placed("BKASH");
        Map<String, String> late = fields(cancelled, "SUCCESS");
        run(cancelled.buyer(), () -> tracking.cancel(cancelled.buyer().email(), cancelled.id()));
        assertTrue(callback(cancelled.buyer(), cancelled.id(), late).contains("no longer open"));
        assertEquals("FAILED", payment(cancelled, "status"));
        assertEquals("CANCELLED", orderStatus(cancelled));

        Placed confirmed = placed("NAGAD");
        Map<String, String> after = fields(confirmed, "SUCCESS");
        Person admin = admin();
        run(admin, () -> payments.confirm(confirmed.id(), 0));
        assertTrue(callback(confirmed.buyer(), confirmed.id(), after).contains("no longer open"));
        assertEquals(0, callbacks(confirmed));
    }

    @Test void aRefundOfASimulatedPaymentGoesThroughTheSimulatedGateway() throws Exception {
        Placed p = placed("NAGAD");
        callback(p.buyer(), p.id(), fields(p, "SUCCESS"));
        Person admin = admin();

        var summary = as(admin, () -> refunds.cancelAndRefund(admin.email(), p.id(), "Changed mind"));

        assertFalse(summary.manual());
        assertEquals("GATEWAY", text("SELECT method FROM payment_refunds WHERE order_id=?", p.id()));
        assertTrue(text("SELECT gateway_reference FROM payment_refunds WHERE order_id=?", p.id()).startsWith("SIM-RF-"));
        assertEquals("REFUNDED", payment(p, "status"));
    }

    @Test void simultaneousResultsForOneAttemptApplyExactlyOne() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(6);
        try {
            for (int round = 0; round < 5; round++) {
                Placed p = placed("BKASH");
                List<Map<String, String>> posts = new ArrayList<>();
                for (String outcome : new String[] {"SUCCESS", "FAILURE", "CANCEL", "SUCCESS", "FAILURE", "CANCEL"}) {
                    posts.add(fields(p, outcome));
                }
                CountDownLatch go = new CountDownLatch(1);
                List<Future<Boolean>> futures = new ArrayList<>();
                for (Map<String, String> post : posts) {
                    futures.add(pool.submit(() -> {
                        go.await();
                        try {
                            return !as(p.buyer(), () -> payments.handleCallback(p.buyer().email(), p.id(), post)).replayed();
                        } catch (ResponseStatusException e) {
                            assertEquals(409, e.getStatusCode().value());
                            return false;
                        }
                    }));
                }
                go.countDown();
                int applied = 0;
                for (Future<Boolean> future : futures) {
                    applied += future.get(30, TimeUnit.SECONDS) ? 1 : 0;
                }

                assertEquals(1, applied);
                assertEquals(1, callbacks(p));
                String outcome = text("SELECT outcome FROM payment_gateway_callbacks WHERE order_id=?", p.id());
                assertEquals(outcome.equals("SUCCESS") ? "COMPLETED" : "FAILED", payment(p, "status"));
                assertEquals(outcome.equals("SUCCESS") ? "PROCESSING" : "PLACED", orderStatus(p));
                assertEquals("1", payment(p, "version"));
            }
        } finally {
            pool.shutdownNow();
        }
    }
}
