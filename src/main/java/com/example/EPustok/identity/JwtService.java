package com.example.EPustok.identity;

import jakarta.servlet.http.*;
import java.time.Instant;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseCookie;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.nimbusds.jose.jwk.source.ImmutableSecret;

@Service
public class JwtService {
    /** Base name of the browser token cookie; {@link #cookieName()} is the name actually used. */
    public static final String COOKIE = "PUSTOK_TOKEN";
    /**
     * Browsers accept a cookie with this prefix only if it is Secure, has Path=/ and no Domain, so a sibling
     * subdomain or a plain HTTP response cannot plant or overwrite it.
     */
    static final String HOST_PREFIX = "__Host-";
    /** Claim holding the account's token version at issue time. */
    static final String VERSION_CLAIM = "ver";
    private static final String HMAC = "HmacSHA256";
    private final JwtEncoder encoder;
    private final JwtDecoder decoder;
    private final JdbcTemplate jdbc;
    private final boolean secure;
    /** Derived from the secret, so CSRF values and JWT signatures never share a key. */
    private final SecretKeySpec csrfKey;
    public JwtService(@Value("${JWT_SECRET}") String secret, @Value("${JWT_COOKIE_SECURE:true}") boolean secure, JdbcTemplate jdbc) {
        byte[] bytes = java.util.Base64.getDecoder().decode(secret);
        if (bytes.length < 32) throw new IllegalArgumentException("JWT_SECRET must contain at least 32 random bytes, Base64 encoded");
        var key = new SecretKeySpec(bytes, "HmacSHA256");
        encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
        var nimbus = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        nimbus.setJwtValidator(JwtValidators.createDefaultWithIssuer("pustok"));
        decoder = nimbus;
        this.jdbc = jdbc; this.secure = secure;
        this.csrfKey = new SecretKeySpec(hmac(key, "pustok-form-csrf-key"), HMAC);
    }
    /**
     * Issues a token carrying the account's current token version. The token methods below are transactional so that
     * each runs its JDBC calls on one pooled connection: with open-in-view off, a request holds no connection of its own.
     */
    @Transactional
    public String issue(String email) {
        var versions = jdbc.queryForList("select token_version from identity_users where lower(email) = lower(?)", Integer.class, email);
        return issue(email, versions.isEmpty() ? 0 : versions.get(0));
    }
    private String issue(String email, int version) {
        var now = Instant.now();
        var claims = JwtClaimsSet.builder().issuer("pustok").subject(email).id(UUID.randomUUID().toString())
                .claim(VERSION_CLAIM, version).issuedAt(now).expiresAt(now.plusSeconds(3600)).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
    }
    /** Token version the token was issued with, or null when it carries none (such tokens are not accepted). */
    public static Integer versionOf(Jwt jwt) {
        return jwt.getClaims().get(VERSION_CLAIM) instanceof Number version ? version.intValue() : null;
    }
    /** CSRF value for forms of a signed-in browser: an HMAC of its JWT cookie that only the server can compute. */
    public String formCsrfToken(String jwt) {
        return java.util.HexFormat.of().formatHex(hmac(csrfKey, jwt));
    }
    private static byte[] hmac(javax.crypto.SecretKey key, String value) {
        try {
            var mac = javax.crypto.Mac.getInstance(HMAC);
            mac.init(key);
            return mac.doFinal(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (java.security.GeneralSecurityException e) { throw new IllegalStateException(e); }
    }
    /** Checks signature, expiry and revocation. Callers must also compare {@link #versionOf} with the account. */
    public Jwt validate(String token) {
        Jwt jwt = decoder.decode(token);
        if (jwt.getId() == null || jwt.getSubject() == null || jwt.getExpiresAt() == null ||
                !jwt.getExpiresAt().isAfter(Instant.now()) ||
                Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from identity_revoked_tokens where token_id=?)", Boolean.class, jwt.getId()))) {
            throw new BadJwtException("Invalid or revoked token");
        }
        return jwt;
    }
    @Transactional
    public void revoke(String token) {
        Jwt jwt = decoder.decode(token);
        jdbc.update("insert into identity_revoked_tokens(token_id, expires_at) values (?, ?) on conflict do nothing",
                jwt.getId(), java.sql.Timestamp.from(jwt.getExpiresAt()));
    }
    /** Whether the browser cookies carry the Secure flag. The CSRF and session cookies follow the same setting. */
    public boolean isSecureCookie() { return secure; }
    /** Name of the token cookie: prefixed with __Host- when cookies are Secure, plain for local HTTP. */
    public String cookieName() { return cookieName(COOKIE); }
    /** A browser rejects a __Host- cookie without Secure, so the prefix is used only when Secure is on. */
    String cookieName(String base) { return secure ? HOST_PREFIX + base : base; }
    /**
     * Signs the account out on every device: raising the token version makes every token issued so far, and every chat
     * connection opened with one, unacceptable. Then ends the current request's login as {@link #logout} does.
     */
    @Transactional
    public void logoutEverywhere(String email, HttpServletRequest request, HttpServletResponse response) {
        jdbc.update("update identity_users set token_version = token_version + 1 where lower(email) = lower(?)", email);
        logout(request, response);
    }
    /** Revokes every token presented with the request, then clears the browser cookie. Used by browser and API logout. */
    @Transactional
    public void logout(HttpServletRequest request, HttpServletResponse response) {
        revokePresented(request);
        cookie(response, "");
        SecurityContextHolder.clearContext();
    }
    /** Issues a new token and revokes every token presented with the request, so every login rotates credentials. */
    @Transactional
    public String rotate(HttpServletRequest request, Authentication authenticated) {
        revokePresented(request);
        // The version read while checking the password, so a disable that lands in between still voids the token.
        return authenticated.getPrincipal() instanceof AccountPrincipal account
                ? issue(authenticated.getName(), account.tokenVersion())
                : issue(authenticated.getName());
    }
    /** A Bearer header token and a cookie token can differ; both are revoked, not just the one extract() prefers. */
    private void revokePresented(HttpServletRequest request) {
        java.util.Set<String> presented = new java.util.LinkedHashSet<>();
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) presented.add(header.substring(7));
        if (request.getCookies() != null) for (Cookie cookie : request.getCookies()) if (cookieName().equals(cookie.getName())) presented.add(cookie.getValue());
        for (String token : presented) {
            if (token == null || token.isBlank()) continue;
            try {
                revoke(token);
            } catch (JwtException ignored) {
                // Malformed, forged or already expired: nothing valid to revoke.
            }
        }
    }
    public String extract(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Bearer ")) return header.substring(7);
        if (request.getCookies() != null) for (Cookie cookie : request.getCookies()) if (cookieName().equals(cookie.getName())) return cookie.getValue();
        return null;
    }
    public void cookie(HttpServletResponse response, String token) {
        response.addHeader("Set-Cookie", ResponseCookie.from(cookieName(), token).httpOnly(true).secure(secure)
                .sameSite("Lax").path("/").maxAge(token.isEmpty() ? 0 : 3600).build().toString());
    }
}
