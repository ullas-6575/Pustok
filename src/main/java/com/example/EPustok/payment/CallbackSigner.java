package com.example.EPustok.payment;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * HMAC-SHA256 signatures with an expiry time for the simulated gateways. Without a configured secret a random key is
 * made at startup: callbacks then stop verifying after a restart, and one instance cannot verify another's.
 */
final class CallbackSigner {
    static final int MIN_SECRET_LENGTH = 32;
    private static final String ALGORITHM = "HmacSHA256";

    private final SecretKeySpec key;
    private final Duration ttl;
    private final Clock clock;

    CallbackSigner(String secret, Duration ttl, Clock clock) {
        byte[] bytes;
        if (secret == null || secret.isBlank()) {
            bytes = new byte[32];
            new SecureRandom().nextBytes(bytes);
        } else {
            if (secret.length() < MIN_SECRET_LENGTH) {
                throw new IllegalArgumentException(
                        "payment.sandbox.signing-secret needs at least " + MIN_SECRET_LENGTH + " characters");
            }
            bytes = secret.getBytes(StandardCharsets.UTF_8);
        }
        if (ttl.isZero() || ttl.isNegative()) {
            throw new IllegalArgumentException("payment.sandbox.callback-ttl must be positive");
        }
        this.key = new SecretKeySpec(bytes, ALGORITHM);
        this.ttl = ttl;
        this.clock = clock;
    }

    /** The expiry, in epoch seconds, of a callback signed now. */
    long expiry() {
        return clock.instant().plus(ttl).getEpochSecond();
    }

    boolean expired(long expiry) {
        return clock.instant().getEpochSecond() > expiry;
    }

    /** Signs the parts. A part may not contain the separator, so two different part lists never sign alike. */
    String sign(String... parts) {
        for (String part : parts) {
            if (part.indexOf('|') >= 0) {
                throw new IllegalArgumentException("A signed field may not contain '|'");
            }
        }
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(mac.doFinal(String.join("|", parts).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 is not available", e);
        }
    }

    /** Constant-time comparison. */
    boolean matches(String signature, String... parts) {
        for (String part : parts) {
            if (part.indexOf('|') >= 0) {
                return false;
            }
        }
        return MessageDigest.isEqual(sign(parts).getBytes(StandardCharsets.UTF_8),
                signature.getBytes(StandardCharsets.UTF_8));
    }
}
