package com.example.EPustok.identity;

import com.example.EPustok.support.PostgresIT;
import com.jayway.jsonpath.JsonPath;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Every sign-in now writes to the database before checking the password. More simultaneous sign-ins than there are
 * pooled connections must still all complete.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "JWT_SECRET=NcGBobrtXXMal+63hf+B9s0jaGbJ4JTyeT1+ZKP4mwc=")
class SigninConcurrencyIT extends PostgresIT {
    @Value("${local.server.port}") int port;
    @Autowired RegistrationService registration;
    @Autowired JdbcTemplate jdbc;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test void moreSimultaneousSignInsThanConnectionsAllSucceed() throws Exception {
        jdbc.update("delete from identity_rate_limits");
        // Below the per-address limit, so none is refused; above the default pool of 10 connections.
        int clients = AuthRateLimiter.IP_MAX_FAILURES - 2;
        List<String> emails = new ArrayList<>();
        for (int i = 0; i < clients; i++) {
            emails.add(registration.register("Parallel", "parallel-" + UUID.randomUUID() + "@example.com",
                    "test-password-1").getEmail());
        }
        var csrf = http.send(HttpRequest.newBuilder(uri("/api/auth/csrf")).build(), HttpResponse.BodyHandlers.ofString());
        String cookie = csrf.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
        String header = JsonPath.read(csrf.body(), "$.headerName");
        String token = JsonPath.read(csrf.body(), "$.token");

        for (int round = 0; round < 3; round++) {
            List<CompletableFuture<HttpResponse<String>>> calls = emails.stream().map(email -> http.sendAsync(
                    HttpRequest.newBuilder(uri("/api/auth/login")).timeout(Duration.ofSeconds(25))
                            .header("Cookie", cookie).header(header, token).header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(
                                    "{\"email\":\"" + email + "\",\"password\":\"test-password-1\"}"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString())).toList();
            for (var call : calls) assertEquals(200, call.join().statusCode());
        }
        assertEquals(0, jdbc.queryForObject("select count(*) from identity_rate_limits", Integer.class));
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }
}
