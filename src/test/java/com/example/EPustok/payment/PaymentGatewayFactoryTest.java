package com.example.EPustok.payment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class PaymentGatewayFactoryTest {

    private final PaymentGatewayFactory factory = new PaymentGatewayFactory(true, true, true);
    private final PaymentGatewayFactory withoutMock = new PaymentGatewayFactory(false);

    @Test void factoryReturnsEachGatewayByKey() {
        assertInstanceOf(CodGateway.class, factory.select("COD"));
        assertInstanceOf(MockGateway.class, factory.select("MOCK"));
        assertInstanceOf(BkashGateway.class, factory.select("BKASH"));
        assertInstanceOf(NagadGateway.class, factory.select("nagad"));
        assertEquals("NAGAD", factory.select(" nagad ").name());
    }

    @Test void factoryRejectsUnknownKeyWithIllegalArgument() {
        assertThrows(IllegalArgumentException.class, () -> factory.select("PAYPAL"));
        assertThrows(IllegalArgumentException.class, () -> factory.select(null));
    }

    @Test void mockIsRejectedWithBadRequestWhenDisabled() {
        assertFalse(withoutMock.isMockEnabled());
        var ex = assertThrows(ResponseStatusException.class, () -> withoutMock.select("MOCK"));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        assertEquals("Unsupported payment method", ex.getReason());
    }

    @Test void onlyCashOnDeliveryIsAvailableByDefault() {
        var defaults = new PaymentGatewayFactory();
        assertInstanceOf(CodGateway.class, defaults.select("COD"));
        assertFalse(defaults.isBkashEnabled());
        assertFalse(defaults.isNagadEnabled());
        for (String key : new String[] {"BKASH", "nagad", "MOCK"}) {
            var ex = assertThrows(ResponseStatusException.class, () -> defaults.select(key));
            assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
            assertEquals("Unsupported payment method", ex.getReason());
        }
        assertThrows(IllegalArgumentException.class, () -> defaults.select("PAYPAL"));
    }

    @Test void eachOptionalGatewayIsEnabledOnItsOwn() {
        var bkashOnly = new PaymentGatewayFactory(false, true, false);
        assertInstanceOf(BkashGateway.class, bkashOnly.select("BKASH"));
        assertThrows(ResponseStatusException.class, () -> bkashOnly.select("NAGAD"));
        assertThrows(ResponseStatusException.class, () -> bkashOnly.select("MOCK"));
    }

    @Test void defaultConstructorHasMockDisabled() {
        assertFalse(new PaymentGatewayFactory().isMockEnabled());
    }
}
