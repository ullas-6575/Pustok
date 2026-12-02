package com.example.EPustok.payment;

import org.springframework.context.ApplicationEventPublisher;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.EPustok.identity.User;
import com.example.EPustok.identity.UserRepository;
import com.example.EPustok.payment.PaymentStore.BuyerOrder;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class PaymentServiceTest {

    private static final String BUYER = "buyer@example.com";
    private static final String OTHER = "other@example.com";
    private static final long BUYER_ID = 7L;
    private static final long OTHER_ID = 8L;
    private static final BigDecimal TOTAL = new BigDecimal("251.00");
    private static final String K1 = "key-1";
    private static final String K2 = "key-2";

    private final UUID order = UUID.randomUUID();
    private InMemoryPaymentStore store;
    private RecordingFactory factory;
    private PaymentService service;
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);

    @BeforeEach void setUp() throws Exception {
        store = new InMemoryPaymentStore();
        factory = new RecordingFactory();
        service = new PaymentService(store, factory, users(Map.of(BUYER, BUYER_ID, OTHER, OTHER_ID)), events);
        store.addOrder(order, BUYER_ID, TOTAL, "PLACED");
    }

    @Test void completedPaymentPublishesOneEventAndAReplayPublishesNoMore() {
        service.pay(BUYER, order, "MOCK", K1, null);
        service.pay(BUYER, order, "MOCK", K1, null);

        verify(events, times(1)).publishEvent(new PaymentCompletedEvent(order));
    }

    @Test void pendingAndDeclinedPaymentsPublishNothing() {
        service.pay(BUYER, order, "MOCK", K1, MockGateway.DECLINE_MARKER);
        service.pay(BUYER, order, "COD", K2, null);

        verifyNoInteractions(events);
    }

    @Test void unknownGatewayKeyIsRejectedAndNothingIsSaved() {
        assertThrows(IllegalArgumentException.class, () -> service.pay(BUYER, order, "PAYPAL", K1, null));
        assertTrue(store.payments.isEmpty());
        assertEquals(0, factory.requests.size());
    }

    @Test void replayOfSameKeyReturnsFirstResultAndSavesOnce() {
        var first = service.pay(BUYER, order, "MOCK", K1, null);
        var replay = service.pay(BUYER, order, "MOCK", K1, null);

        assertEquals(first, replay);
        assertEquals(PaymentStatus.COMPLETED, replay.status());
        assertEquals(1, store.payments.size());
        assertEquals(1, factory.requests.size());
    }

    @Test void replayOfFailedKeyReturnsFailureWithoutChargingAgain() {
        service.pay(BUYER, order, "MOCK", K1, MockGateway.DECLINE_MARKER);
        var replay = service.pay(BUYER, order, "MOCK", K1, MockGateway.DECLINE_MARKER);

        assertEquals(PaymentStatus.FAILED, replay.status());
        assertEquals(1, store.payments.size());
        assertEquals(1, factory.requests.size());
    }

    @Test void sameKeyOnAnotherOrderIsRejectedWith409() {
        UUID other = UUID.randomUUID();
        store.addOrder(other, BUYER_ID, new BigDecimal("10.00"), "PLACED");
        service.pay(BUYER, order, "COD", K1, null);

        var ex = assertThrows(ResponseStatusException.class, () -> service.pay(BUYER, other, "COD", K1, null));
        assertEquals(HttpStatus.CONFLICT.value(), ex.getStatusCode().value());
        assertEquals(1, store.payments.size());
    }

    @Test void completedPaymentCannotBeChargedAgainWith409() {
        service.pay(BUYER, order, "MOCK", K1, null);

        var ex = assertThrows(ResponseStatusException.class, () -> service.pay(BUYER, order, "MOCK", K2, null));
        assertEquals(HttpStatus.CONFLICT.value(), ex.getStatusCode().value());
        assertEquals(1, factory.requests.size());
        assertEquals(1, store.payments.size());
    }

    @Test void failedPaymentCanBeRetriedWithNewKey() {
        var failed = service.pay(BUYER, order, "MOCK", K1, MockGateway.DECLINE_MARKER);
        assertEquals(PaymentStatus.FAILED, failed.status());

        var retry = service.pay(BUYER, order, "MOCK", K2, null);

        assertEquals(PaymentStatus.COMPLETED, retry.status());
        assertEquals(1, store.payments.size());
        assertEquals(K2, store.payments.get(0).idempotencyKey());
        assertEquals("PROCESSING", store.orders.get(order).status());
    }

    @Test void anotherBuyerCannotPayOrderWith404() {
        var ex = assertThrows(ResponseStatusException.class, () -> service.pay(OTHER, order, "MOCK", K1, null));
        assertEquals(HttpStatus.NOT_FOUND.value(), ex.getStatusCode().value());
        assertTrue(store.payments.isEmpty());
        assertEquals(0, factory.requests.size());
    }

    @Test void amountIsTakenFromOrderTotalNotRequest() {
        service.pay(BUYER, order, "COD", K1, null);

        assertEquals(TOTAL, factory.requests.get(0).amount());
        assertEquals(TOTAL, store.payments.get(0).amount());
    }

    @Test void completedMockPaymentMovesPlacedOrderToProcessing() {
        service.pay(BUYER, order, "MOCK", K1, null);

        assertEquals("PROCESSING", store.orders.get(order).status());
    }

    @Test void codPaymentIsPendingAndLeavesOrderPlaced() {
        var payment = service.pay(BUYER, order, "COD", K1, null);

        assertEquals(PaymentStatus.PENDING, payment.status());
        assertEquals("PLACED", store.orders.get(order).status());
    }

    @Test void failedPaymentLeavesOrderUnpaidAndPlaced() {
        service.pay(BUYER, order, "MOCK", K1, MockGateway.DECLINE_MARKER);

        assertEquals("PLACED", store.orders.get(order).status());
    }

    @Test void pendingPaymentBlocksNewAttemptWith409() {
        service.pay(BUYER, order, "COD", K1, null);

        var ex = assertThrows(ResponseStatusException.class, () -> service.pay(BUYER, order, "MOCK", K2, null));
        assertEquals(HttpStatus.CONFLICT.value(), ex.getStatusCode().value());
        assertEquals(1, store.payments.size());
    }

    @Test void mockGatewayIsRejectedWhenDisabledAndNothingIsCharged() throws Exception {
        var disabled = new PaymentService(store, new PaymentGatewayFactory(false), users(Map.of(BUYER, BUYER_ID)), mock(ApplicationEventPublisher.class));

        var ex = assertThrows(ResponseStatusException.class, () -> disabled.pay(BUYER, order, "MOCK", K1, null));
        assertEquals(HttpStatus.BAD_REQUEST.value(), ex.getStatusCode().value());
        assertEquals("Unsupported payment method", ex.getReason());
        assertTrue(store.payments.isEmpty());
        assertEquals("PLACED", store.orders.get(order).status());
    }

    @Test void cancelledOrderCannotBePaidWith409() {
        UUID cancelled = UUID.randomUUID();
        store.addOrder(cancelled, BUYER_ID, new BigDecimal("10.00"), "CANCELLED");

        var ex = assertThrows(ResponseStatusException.class, () -> service.pay(BUYER, cancelled, "MOCK", K1, null));
        assertEquals(HttpStatus.CONFLICT.value(), ex.getStatusCode().value());
        assertTrue(store.payments.isEmpty());
    }

    @Test void adminConfirmsPendingOnlinePaymentAndOrderMovesToProcessing() {
        var enabled = new PaymentService(store, new PaymentGatewayFactory(false, true, false), usersUnchecked(), events);
        enabled.pay(BUYER, order, "BKASH", K1, null);
        assertEquals("BKASH", store.methods.get(order));

        enabled.confirm(order, seen(order));
        verify(events).publishEvent(new PaymentCompletedEvent(order));

        assertEquals(PaymentStatus.COMPLETED, store.payments.get(0).status());
        assertEquals("PROCESSING", store.orders.get(order).status());
        assertEquals(HttpStatus.CONFLICT,
                assertThrows(ResponseStatusException.class, () -> enabled.fail(order, seen(order))).getStatusCode());
    }

    @Test void adminFailsPendingPaymentThenBuyerRetries() {
        var enabled = new PaymentService(store, new PaymentGatewayFactory(false, true, true), usersUnchecked(), mock(ApplicationEventPublisher.class));
        enabled.pay(BUYER, order, "BKASH", K1, null);

        enabled.fail(order, seen(order));
        assertEquals(PaymentStatus.FAILED, store.payments.get(0).status());
        assertEquals("PLACED", store.orders.get(order).status());

        assertEquals(PaymentStatus.PENDING, enabled.pay(BUYER, order, "NAGAD", K2, null).status());
        assertEquals("NAGAD", store.methods.get(order));
    }

    /** The admin looked at the first attempt; it failed and the buyer retried before the admin pressed a button. */
    @Test void adminCannotSettleANewerAttemptThanTheOneSeen() {
        var enabled = new PaymentService(store, new PaymentGatewayFactory(false, true, true), usersUnchecked(), events);
        enabled.pay(BUYER, order, "BKASH", K1, null);
        long first = seen(order);
        enabled.fail(order, first);
        enabled.pay(BUYER, order, "NAGAD", K2, null);

        for (Runnable stale : List.<Runnable>of(() -> enabled.confirm(order, first), () -> enabled.fail(order, first))) {
            var refused = assertThrows(ResponseStatusException.class, stale::run);
            assertEquals(HttpStatus.CONFLICT, refused.getStatusCode());
            assertTrue(refused.getReason().contains("changed since you opened"), refused.getReason());
        }

        assertEquals(PaymentStatus.PENDING, store.payments.get(0).status());
        assertEquals("PLACED", store.orders.get(order).status());
        verifyNoInteractions(events);
        enabled.confirm(order, seen(order));
        assertEquals(PaymentStatus.COMPLETED, store.payments.get(0).status());
    }

    @Test void cashOnDeliveryCannotBeSettledByHand() {
        service.pay(BUYER, order, "COD", K1, null);

        assertEquals(HttpStatus.CONFLICT,
                assertThrows(ResponseStatusException.class, () -> service.confirm(order, seen(order))).getStatusCode());
        assertEquals(HttpStatus.CONFLICT,
                assertThrows(ResponseStatusException.class, () -> service.fail(order, seen(order))).getStatusCode());
        assertEquals(PaymentStatus.PENDING, store.payments.get(0).status());
    }

    @Test void aRefundIsRecordedOnceAndTheGatewayIsNotAskedAgain() {
        service.pay(BUYER, order, "MOCK", K1, null);

        Refund first = service.refund(order, 5L, new BigDecimal("200.00"), "Reason", 1L);
        Refund replay = service.refund(order, 5L, new BigDecimal("200.00"), "Another reason", 2L);

        assertEquals(first, replay);
        assertEquals(Refund.Method.GATEWAY, first.method());
        assertEquals(PaymentStatus.COMPLETED, store.payments.get(0).status());
        assertEquals(new BigDecimal("200.00"), store.payments.get(0).refundedAmount());
        service.refund(order, 6L, new BigDecimal("51.00"), "Rest", 1L);
        assertEquals(PaymentStatus.REFUNDED, store.payments.get(0).status());
    }

    @Test void aRefundNeedsACompletedPaymentAndCannotExceedWhatIsHeld() {
        service.pay(BUYER, order, "COD", K1, null);
        assertConflict(() -> service.refund(order, 5L, BigDecimal.ONE, "Reason", 1L), "completed payment");

        UUID paid = UUID.randomUUID();
        store.addOrder(paid, BUYER_ID, TOTAL, "PLACED");
        service.pay(BUYER, paid, "MOCK", K2, null);
        for (BigDecimal amount : new BigDecimal[] {new BigDecimal("251.01"), BigDecimal.ZERO, BigDecimal.ONE.negate()}) {
            assertConflict(() -> service.refund(paid, 5L, amount, "Reason", 1L), "more than the amount");
        }
        assertTrue(store.refunds.isEmpty());
    }

    @Test void nothingIsRecordedWhenTheGatewayRefusesOrIsSwitchedOff() throws Exception {
        service.pay(BUYER, order, "MOCK", K1, null);
        var refusing = new PaymentGatewayFactory(true) {
            @Override public Optional<PaymentGateway> enabled(String name) {
                return Optional.of(new MockGateway() {
                    @Override public RefundResult refund(RefundRequest request) {
                        return RefundResult.refused();
                    }
                });
            }
        };
        var users = users(Map.of(BUYER, BUYER_ID));

        assertConflict(() -> new PaymentService(store, refusing, users, events)
                .refund(order, 5L, BigDecimal.TEN, "Reason", 1L), "refused");
        assertConflict(() -> new PaymentService(store, new PaymentGatewayFactory(false), users, events)
                .refund(order, 5L, BigDecimal.TEN, "Reason", 1L), "Enable the MOCK gateway");

        assertTrue(store.refunds.isEmpty());
        assertEquals(BigDecimal.ZERO, store.payments.get(0).refundedAmount());
    }

    private static void assertConflict(Runnable action, String because) {
        var refused = assertThrows(ResponseStatusException.class, action::run);
        assertEquals(HttpStatus.CONFLICT, refused.getStatusCode());
        assertTrue(refused.getReason().contains(because), refused.getReason());
    }

    // ---- helpers ----

    /** The version the admin order page would post for this order's payment. */
    private long seen(UUID orderId) {
        return store.findByOrder(orderId).orElseThrow().version();
    }

    private static UserRepository usersUnchecked() {
        try {
            return users(Map.of(BUYER, BUYER_ID));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Wraps the real factory and records each request that reaches a gateway, so tests can count charges. */
    static final class RecordingFactory extends PaymentGatewayFactory {
        final List<PaymentRequest> requests = new ArrayList<>();

        RecordingFactory() {
            super(true);
        }

        @Override
        public PaymentGateway select(String key) {
            PaymentGateway real = super.select(key);
            return new PaymentGateway() {
                @Override public String name() { return real.name(); }
                @Override public PaymentResult charge(PaymentRequest request) {
                    requests.add(request);
                    return real.charge(request);
                }
            };
        }
    }

    /** In-memory PaymentStore. It enforces the same UNIQUE rules as V12 so the service logic is exercised. */
    static final class InMemoryPaymentStore implements PaymentStore {
        final Map<UUID, BuyerOrder> orders = new HashMap<>();
        final Map<UUID, Long> buyerOf = new HashMap<>();
        final List<PaymentRecord> payments = new ArrayList<>();
        final Map<UUID, String> methods = new HashMap<>();

        void addOrder(UUID id, long buyer, BigDecimal total, String status) {
            orders.put(id, new BuyerOrder(id, total, status));
            buyerOf.put(id, buyer);
        }

        @Override public Optional<BuyerOrder> findBuyerOrder(long buyerId, UUID orderId) {
            return buyerOf.containsKey(orderId) && buyerOf.get(orderId) == buyerId
                    ? Optional.ofNullable(orders.get(orderId)) : Optional.empty();
        }

        @Override public Optional<BuyerOrder> lockBuyerOrder(long buyerId, UUID orderId) {
            return findBuyerOrder(buyerId, orderId);
        }

        @Override public Optional<BuyerOrder> lockOrder(UUID orderId) {
            return Optional.ofNullable(orders.get(orderId));
        }

        @Override public boolean settlePending(UUID orderId, PaymentStatus result, long version) {
            for (int i = 0; i < payments.size(); i++) {
                PaymentRecord p = payments.get(i);
                if (p.orderId().equals(orderId) && p.status() == PaymentStatus.PENDING && p.version() == version) {
                    payments.set(i, new PaymentRecord(orderId, p.gateway(), p.amount(), result, p.idempotencyKey(),
                            p.version() + 1));
                    return true;
                }
            }
            return false;
        }

        @Override public void recordAttempt(UUID orderId, String gateway) {
            methods.put(orderId, gateway);
        }

        @Override public Optional<PaymentRecord> findByIdempotencyKey(String idempotencyKey) {
            return payments.stream().filter(p -> p.idempotencyKey().equals(idempotencyKey)).findFirst();
        }

        @Override public Optional<PaymentRecord> findByOrder(UUID orderId) {
            return payments.stream().filter(p -> p.orderId().equals(orderId)).findFirst();
        }

        final Map<UUID, Map<Long, GatewayCallback.Outcome>> callbacks = new HashMap<>();
        final Map<UUID, Map<Long, Refund>> refunds = new HashMap<>();

        @Override public void saveTransaction(UUID orderId, String transactionId) {
            payments.replaceAll(p -> p.orderId().equals(orderId) ? new PaymentRecord(orderId, p.gateway(), p.amount(),
                    p.status(), p.idempotencyKey(), p.version(), p.collectedAmount(), p.refundedAmount(), transactionId) : p);
        }

        @Override public Optional<GatewayCallback.Outcome> findCallback(UUID orderId, long attempt) {
            return Optional.ofNullable(callbacks.getOrDefault(orderId, Map.of()).get(attempt));
        }

        @Override public void insertCallback(UUID orderId, GatewayCallback callback) {
            callbacks.computeIfAbsent(orderId, k -> new HashMap<>()).put(callback.attempt(), callback.outcome());
        }

        @Override public Optional<Refund> findRefund(UUID orderId, long sellerId) {
            return Optional.ofNullable(refunds.getOrDefault(orderId, Map.of()).get(sellerId));
        }

        @Override public void insertRefund(Refund refund) {
            refunds.computeIfAbsent(refund.orderId(), k -> new HashMap<>()).put(refund.sellerId(), refund);
        }

        @Override public boolean addRefunded(UUID orderId, BigDecimal amount) {
            for (int i = 0; i < payments.size(); i++) {
                PaymentRecord p = payments.get(i);
                if (p.orderId().equals(orderId) && p.status() == PaymentStatus.COMPLETED
                        && amount.compareTo(p.refundable()) <= 0) {
                    BigDecimal refunded = p.refundedAmount().add(amount);
                    payments.set(i, new PaymentRecord(orderId, p.gateway(), p.amount(),
                            refunded.compareTo(p.collected()) == 0 ? PaymentStatus.REFUNDED : p.status(),
                            p.idempotencyKey(), p.version() + 1, p.collectedAmount(), refunded, p.transactionId()));
                    return true;
                }
            }
            return false;
        }

        @Override public void insert(PaymentRecord payment) {
            if (findByOrder(payment.orderId()).isPresent() || findByIdempotencyKey(payment.idempotencyKey()).isPresent()) {
                throw new DuplicateKeyException("unique constraint violated");
            }
            payments.add(payment);
        }

        @Override public boolean replaceFailed(UUID orderId, PaymentRecord payment) {
            for (int i = 0; i < payments.size(); i++) {
                PaymentRecord p = payments.get(i);
                if (p.orderId().equals(orderId) && p.status() == PaymentStatus.FAILED) {
                    payments.set(i, new PaymentRecord(orderId, payment.gateway(), payment.amount(), payment.status(),
                            payment.idempotencyKey(), payments.get(i).version() + 1));
                    return true;
                }
            }
            return false;
        }

        @Override public boolean markOrderProcessing(UUID orderId) {
            BuyerOrder o = orders.get(orderId);
            if (o == null || !"PLACED".equals(o.status())) {
                return false;
            }
            orders.put(orderId, new BuyerOrder(o.id(), o.total(), "PROCESSING"));
            return true;
        }
    }

    private static UserRepository users(Map<String, Long> idsByEmail) throws Exception {
        var repo = mock(UserRepository.class);
        for (var entry : idsByEmail.entrySet()) {
            var user = new User("Name", entry.getKey(), "hash");
            Field id = User.class.getDeclaredField("id");
            id.setAccessible(true);
            id.set(user, entry.getValue());
            when(repo.findByEmailIgnoreCase(entry.getKey())).thenReturn(Optional.of(user));
        }
        return repo;
    }
}
