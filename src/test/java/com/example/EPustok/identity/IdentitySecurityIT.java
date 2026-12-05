package com.example.EPustok.identity;

import com.example.EPustok.support.PostgresIT;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.*;

/** Token versions maintained by the database, and the public surface of the running server. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "JWT_SECRET=NcGBobrtXXMal+63hf+B9s0jaGbJ4JTyeT1+ZKP4mwc=",
        "management.endpoints.web.exposure.include=health,info,env,prometheus",
        // Metric export is off in tests unless asked for.
        "management.prometheus.metrics.export.enabled=true"})
class IdentitySecurityIT extends PostgresIT {
    @Value("${local.server.port}") int port;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService tokens;
    @Autowired org.springframework.security.crypto.password.PasswordEncoder passwords;
    @Autowired Environment environment;

    private final HttpClient http = HttpClient.newHttpClient();

    private User account() {
        return users.saveAndFlush(new User("Token test", "token-" + UUID.randomUUID() + "@example.com", "test-only"));
    }

    private HttpResponse<String> get(String path, String bearer) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (bearer != null) request.header("Authorization", "Bearer " + bearer);
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private int version(User user) {
        return jdbc.queryForObject("select token_version from identity_users where id = ?", Integer.class, user.getId());
    }

    @Test void disableThenEnableDoesNotReviveOldTokens() throws Exception {
        User user = account();
        String before = tokens.issue(user.getEmail());
        assertEquals(200, get("/api/auth/me", before).statusCode());

        int issuedAt = version(user);
        user.setEnabled(false);
        user = users.saveAndFlush(user);
        assertEquals(issuedAt + 1, version(user));
        assertEquals(401, get("/api/auth/me", before).statusCode());

        User disabled = users.findById(user.getId()).orElseThrow();
        disabled.setEnabled(true);
        users.saveAndFlush(disabled);
        assertEquals(issuedAt + 1, version(user), "enabling keeps the version");
        assertEquals(401, get("/api/auth/me", before).statusCode());
        assertEquals(200, get("/api/auth/me", tokens.issue(user.getEmail())).statusCode());
    }

    @Test void roleChangeThroughAnyWriterInvalidatesOldTokens() throws Exception {
        User user = account();
        String before = tokens.issue(user.getEmail());

        // The same entity path that seller approval and the admin page use.
        int issuedAt = version(user);
        User loaded = users.findById(user.getId()).orElseThrow();
        loaded.grantRole(Role.MERCHANT);
        users.saveAndFlush(loaded);

        assertEquals(issuedAt + 1, version(user));
        assertEquals(401, get("/api/auth/me", before).statusCode());
        assertEquals(200, get("/api/auth/me", tokens.issue(user.getEmail())).statusCode());
    }

    @Test void savingAStaleEntityCannotLowerTheVersion() {
        User stale = account();
        int created = version(stale);
        jdbc.update("update identity_users set enabled = false where id = ?", stale.getId());
        jdbc.update("update identity_users set enabled = true where id = ?", stale.getId());

        users.saveAndFlush(stale);

        assertEquals(created + 1, version(stale), "an unchanged role set is not rewritten");
    }

    @Test void healthIsPublicWithoutDetailsAndOtherManagementPathsAreNot() throws Exception {
        var health = get("/actuator/health", null);
        assertEquals(200, health.statusCode());
        assertTrue(health.body().contains("\"status\":\"UP\""));
        assertFalse(health.body().contains("components"));
        assertFalse(health.body().contains("details"));
        for (String path : java.util.List.of("/actuator", "/actuator/env", "/actuator/info")) {
            var response = get(path, null);
            assertEquals(302, response.statusCode(), path);
            assertTrue(response.headers().firstValue("Location").orElse("").endsWith("/signin"), path);
        }
    }

    /** A browser holding a dead token must be able to sign in with the first form it is shown. */
    @Test void theSigninFormShownWithAStaleCookieSubmitsSuccessfully() throws Exception {
        User user = users.saveAndFlush(new User("Stale", "stale-" + UUID.randomUUID() + "@example.com",
                passwords.encode("test-password-1")));
        String stale = tokens.issue(user.getEmail());
        tokens.revoke(stale);

        var page = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/signin"))
                .header("Cookie", tokens.cookieName() + "=" + stale).build(), HttpResponse.BodyHandlers.ofString());
        var matcher = java.util.regex.Pattern.compile("name=\"_csrf\" value=\"([^\"]+)\"").matcher(page.body());
        assertTrue(matcher.find());
        String csrfCookie = page.headers().allValues("Set-Cookie").stream()
                .filter(value -> value.startsWith("__Host-PUSTOK_CSRF=")).map(value -> value.split(";", 2)[0])
                .findFirst().orElseThrow(() -> new AssertionError("no CSRF cookie for the anonymous form"));

        // The browser has dropped the dead token cookie, as the response told it to.
        String form = "_csrf=" + matcher.group(1) + "&email=" + user.getEmail() + "&password=test-password-1";
        var signin = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/signin"))
                .header("Cookie", csrfCookie).header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form)).build(), HttpResponse.BodyHandlers.ofString());

        assertEquals(302, signin.statusCode());
        assertTrue(signin.headers().firstValue("Location").orElse("").endsWith("/catalog"));
    }

    @Test void prometheusMetricsAreServedToAdminsOnly() throws Exception {
        var anonymous = get("/actuator/prometheus", null);
        assertEquals(302, anonymous.statusCode());
        assertTrue(anonymous.headers().firstValue("Location").orElse("").endsWith("/signin"));

        User buyer = account();
        User seller = account();
        seller.grantRole(Role.MERCHANT);
        users.saveAndFlush(seller);
        User admin = account();
        admin.replaceRoles(java.util.EnumSet.of(Role.ADMIN));
        users.saveAndFlush(admin);

        for (User refused : java.util.List.of(buyer, seller)) {
            var response = get("/actuator/prometheus", tokens.issue(refused.getEmail()));
            assertEquals(403, response.statusCode());
            assertFalse(response.body().contains("jvm_"));
        }
        var metrics = get("/actuator/prometheus", tokens.issue(admin.getEmail()));
        assertEquals(200, metrics.statusCode());
        assertTrue(metrics.body().contains("jvm_memory_used_bytes"));
    }

    @Test void publicPagesCarryPoliciesAndErrorsStayGeneric() throws Exception {
        var signin = get("/signin", null);
        assertEquals(200, signin.statusCode());
        assertEquals(SecurityConfig.CONTENT_SECURITY_POLICY, signin.headers().firstValue("Content-Security-Policy").orElse(null));
        assertEquals("same-origin", signin.headers().firstValue("Referrer-Policy").orElse(null));
        var error = get("/error?trace=true&message=true&errors=true", null);
        assertFalse(error.body().contains("\"trace\""));
        // Opening /error directly is not a server error: there is nothing to show.
        assertEquals(404, error.statusCode());
        var icon = get("/images/favicon.svg", null);
        assertEquals(200, icon.statusCode());
        assertEquals("image/svg+xml", icon.headers().firstValue("Content-Type").orElse(null));
        for (String script : java.util.List.of("/js/app.js", "/js/resell.js", "/js/chat.js")) {
            assertEquals(200, get(script, null).statusCode(), script);
        }
        assertEquals("never", environment.getProperty("spring.web.error.include-stacktrace"));
        assertEquals("none", environment.getProperty("server.forward-headers-strategy"));
    }
}
