package com.example.EPustok.payment;

import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * Factory: the only place that knows the concrete gateway classes. COD is always available. MOCK completes charges
 * without money, and bKash and Nagad are local simulations (SimulatedGateway) whose payments stay PENDING until the
 * buyer finishes the simulated page or an admin settles them. None moves money, so each of the three is registered
 * only when its payment.*-enabled property is true. A disabled gateway is rejected with 400; an unknown key with
 * IllegalArgumentException.
 */
@Component
public class PaymentGatewayFactory {
    private static final Set<String> OPTIONAL = Set.of("MOCK", "BKASH", "NAGAD");

    private final Map<String, PaymentGateway> gateways;

    /** Cash on delivery only. */
    public PaymentGatewayFactory() {
        this(false, false, false);
    }

    /** Mock as given; bKash and Nagad disabled. */
    public PaymentGatewayFactory(boolean mockEnabled) {
        this(mockEnabled, false, false);
    }

    /** Simulated gateways sign with a random key and the default lifetime. */
    public PaymentGatewayFactory(boolean mockEnabled, boolean bkashEnabled, boolean nagadEnabled) {
        this(mockEnabled, bkashEnabled, nagadEnabled, "", Duration.ofMinutes(15));
    }

    @Autowired
    public PaymentGatewayFactory(@Value("${payment.mock-enabled:false}") boolean mockEnabled,
                                 @Value("${payment.bkash-enabled:false}") boolean bkashEnabled,
                                 @Value("${payment.nagad-enabled:false}") boolean nagadEnabled,
                                 @Value("${payment.sandbox.signing-secret:}") String sandboxSecret,
                                 @Value("${payment.sandbox.callback-ttl:PT15M}") Duration callbackTtl) {
        CallbackSigner signer = new CallbackSigner(sandboxSecret, callbackTtl, Clock.systemUTC());
        Map<String, PaymentGateway> map = new HashMap<>();
        map.put("COD", new CodGateway());
        if (mockEnabled) {
            map.put("MOCK", new MockGateway());
        }
        if (bkashEnabled) {
            map.put("BKASH", new BkashGateway(signer));
        }
        if (nagadEnabled) {
            map.put("NAGAD", new NagadGateway(signer));
        }
        this.gateways = Map.copyOf(map);
    }

    /** The gateway of a stored payment, when it is enabled now. */
    public Optional<PaymentGateway> enabled(String name) {
        return Optional.ofNullable(name == null ? null : gateways.get(name));
    }

    /** The enabled simulated gateway with this name, if any. */
    public Optional<SimulatedGateway> simulated(String name) {
        return enabled(name).filter(SimulatedGateway.class::isInstance).map(SimulatedGateway.class::cast);
    }

    public boolean isMockEnabled() {
        return gateways.containsKey("MOCK");
    }

    public boolean isBkashEnabled() {
        return gateways.containsKey("BKASH");
    }

    public boolean isNagadEnabled() {
        return gateways.containsKey("NAGAD");
    }

    public PaymentGateway select(String key) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("Choose a payment gateway.");
        }
        String normalized = key.trim().toUpperCase(Locale.ROOT);
        PaymentGateway gateway = gateways.get(normalized);
        if (gateway != null) {
            return gateway;
        }
        if (OPTIONAL.contains(normalized)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported payment method");
        }
        throw new IllegalArgumentException("Unknown payment gateway: " + key);
    }
}
