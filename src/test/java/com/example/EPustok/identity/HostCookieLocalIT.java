package com.example.EPustok.identity;

import com.example.EPustok.support.PostgresIT;
import java.net.http.HttpClient;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.*;

/** The local HTTP demo (JWT_COOKIE_SECURE=false): plain cookie names, which a browser accepts without HTTPS. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "JWT_SECRET=NcGBobrtXXMal+63hf+B9s0jaGbJ4JTyeT1+ZKP4mwc=", "JWT_COOKIE_SECURE=false"})
class HostCookieLocalIT extends PostgresIT {
    @Value("${local.server.port}") int port;

    @Test void signingInOverPlainHttpUsesUnprefixedCookiesWithoutSecure() throws Exception {
        List<String> cookies = HostCookieIT.SigninJourney.cookies(HttpClient.newHttpClient(), port);
        for (String name : List.of("PUSTOK_CSRF", "JSESSIONID", "PUSTOK_TOKEN")) {
            assertTrue(cookies.stream().anyMatch(value -> value.startsWith(name + "=")), name + " in " + cookies);
        }
        assertTrue(cookies.stream().noneMatch(value -> value.startsWith("__Host-") || value.contains("; Secure")),
                cookies.toString());
    }
}
