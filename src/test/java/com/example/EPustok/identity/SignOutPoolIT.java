package com.example.EPustok.identity;

import com.example.EPustok.support.PostgresIT;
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

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Sign-outs run while the pool has only two connections, and there are four times as many of them at once. Each
 * request needs a connection for its authentication and for the revocation, so none may hold one while waiting for another.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"JWT_SECRET=NcGBobrtXXMal+63hf+B9s0jaGbJ4JTyeT1+ZKP4mwc=",
                "spring.datasource.hikari.maximum-pool-size=2",
                "spring.datasource.hikari.minimum-idle=2",
                "spring.datasource.hikari.connection-timeout=5000"})
class SignOutPoolIT extends PostgresIT {
    @Value("${local.server.port}") int port;
    @Autowired RegistrationService registration;
    @Autowired JwtService tokens;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test void moreSimultaneousSignOutsThanConnectionsAllSucceed() throws Exception {
        List<String> bearer = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            String email = registration.register("Parallel", "signout-" + UUID.randomUUID() + "@example.com",
                    "test-password-1").getEmail();
            bearer.add(tokens.issue(email));
        }

        List<CompletableFuture<HttpResponse<String>>> calls = new ArrayList<>();
        for (int i = 0; i < bearer.size(); i++) {
            // Half sign out here, half on every device; both revoke the presented token.
            String path = i % 2 == 0 ? "/api/auth/logout" : "/api/auth/logout-all";
            calls.add(http.sendAsync(HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(25))
                    .header("Authorization", "Bearer " + bearer.get(i))
                    .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString()));
        }
        for (var call : calls) assertEquals(200, call.join().statusCode());

        for (String token : bearer) {
            var me = http.send(HttpRequest.newBuilder(uri("/api/auth/me")).timeout(Duration.ofSeconds(25))
                    .header("Authorization", "Bearer " + token).GET().build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(401, me.statusCode(), "a signed-out token is refused");
        }
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }
}
