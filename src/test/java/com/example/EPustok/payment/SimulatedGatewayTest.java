package com.example.EPustok.payment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SimulatedGatewayTest {

    private static final String SECRET = "unit-test-only-signing-secret-0123456789";
    private static final Instant NOW = Instant.parse("2030-01-01T00:00:00Z");
    private final UUID order = UUID.randomUUID();

    private static BkashGateway bkash(String secret, Instant now) {
        return new BkashGateway(new CallbackSigner(secret, Duration.ofMinutes(15), Clock.fixed(now, ZoneOffset.UTC)));
    }

    private Map<String, String> signed(SimulatedGateway gateway, GatewayCallback.Outcome outcome) {
        return gateway.signedCallback(order, 3, new BigDecimal("251.00"), outcome);
    }

    @Test void aSignedCallbackVerifiesWithTheValuesThatWereSigned() {
        var gateway = bkash(SECRET, NOW);

        GatewayCallback success = gateway.verifyCallback(order, signed(gateway, GatewayCallback.Outcome.SUCCESS)).orElseThrow();
        GatewayCallback cancel = gateway.verifyCallback(order, signed(gateway, GatewayCallback.Outcome.CANCEL)).orElseThrow();

        assertEquals(3, success.attempt());
        assertEquals(new BigDecimal("251.00"), success.amount());
        assertTrue(success.transactionId().startsWith("SIM-BKASH-"));
        assertNull(cancel.transactionId());
    }

    @Test void forgedAlteredForeignAndExpiredCallbacksAreRejected() {
        var gateway = bkash(SECRET, NOW);
        var fields = signed(gateway, GatewayCallback.Outcome.SUCCESS);

        assertTrue(gateway.verifyCallback(UUID.randomUUID(), fields).isEmpty(), "another order");
        for (String name : fields.keySet()) {
            Map<String, String> altered = new LinkedHashMap<>(fields);
            altered.put(name, fields.get(name) + "1");
            assertTrue(gateway.verifyCallback(order, altered).isEmpty(), name);
            altered.put(name, "a|b");
            assertTrue(gateway.verifyCallback(order, altered).isEmpty(), name);
            altered.remove(name);
            assertTrue(gateway.verifyCallback(order, altered).isEmpty(), name);
        }
        assertTrue(bkash(SECRET.replace('0', '9'), NOW).verifyCallback(order, fields).isEmpty(), "another key");
        assertTrue(bkash("", NOW).verifyCallback(order, fields).isEmpty(), "a random key");
        var nagad = new NagadGateway(new CallbackSigner(SECRET, Duration.ofMinutes(15), Clock.fixed(NOW, ZoneOffset.UTC)));
        assertTrue(nagad.verifyCallback(order, fields).isEmpty(), "another gateway");
        assertTrue(bkash(SECRET, NOW.plusSeconds(899)).verifyCallback(order, fields).isPresent());
        assertTrue(bkash(SECRET, NOW.plusSeconds(901)).verifyCallback(order, fields).isEmpty(), "expired");
    }

    @Test void refundsAreAcceptedOnlyForItsOwnTransactionsAndRepeatTheSameReference() {
        var gateway = bkash(SECRET, NOW);
        var request = new RefundRequest(order, "SIM-BKASH-1", BigDecimal.TEN, "refund:a");

        RefundResult first = gateway.refund(request);

        assertEquals(RefundResult.Outcome.ACCEPTED, first.outcome());
        assertEquals(first.reference(), gateway.refund(request).reference());
        assertNotEquals(first.reference(),
                gateway.refund(new RefundRequest(order, "SIM-BKASH-1", BigDecimal.TEN, "refund:b")).reference());
        for (String transaction : new String[] {null, "SIM-NAGAD-1", "MOCK-1"}) {
            assertEquals(RefundResult.Outcome.MANUAL,
                    gateway.refund(new RefundRequest(order, transaction, BigDecimal.TEN, "refund:a")).outcome());
        }
        assertEquals(RefundResult.Outcome.MANUAL, new CodGateway().refund(request).outcome());
    }

    @Test void weakSettingsStopStartup() {
        assertThrows(IllegalArgumentException.class,
                () -> new CallbackSigner("short", Duration.ofMinutes(1), Clock.systemUTC()));
        assertThrows(IllegalArgumentException.class,
                () -> new CallbackSigner(SECRET, Duration.ZERO, Clock.systemUTC()));
    }
}
