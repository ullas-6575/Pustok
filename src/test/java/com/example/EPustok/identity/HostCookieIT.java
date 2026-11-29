package com.example.EPustok.identity;

import com.example.EPustok.support.PostgresIT;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Cookie names with Secure on, as set by the running server (token, CSRF and session cookie). With Secure off the plain
 * names are covered by HostCookieLocalIT.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "JWT_SECRET=NcGBobrtXXMal+63hf+B9s0jaGbJ4JTyeT1+ZKP4mwc=", "JWT_COOKIE_SECURE=true"})
class HostCookieIT extends PostgresIT {
    @Value("${local.server.port}") int port;
    private final HttpClient http = HttpClient.newHttpClient();

    @Test void everyCookieIsHostPrefixedSecureAndRootScoped() throws Exception {
        List<String> cookies = SigninJourney.cookies(http, port);
        for (String name : List.of("__Host-PUSTOK_CSRF", "__Host-PUSTOK_SESSION", "__Host-PUSTOK_TOKEN")) {
            String cookie = cookies.stream().filter(value -> value.startsWith(name + "=")).findFirst()
                    .orElseThrow(() -> new AssertionError("no " + name + " in " + cookies));
            assertTrue(cookie.contains("; Secure"), cookie);
            assertTrue(cookie.contains("; Path=/"), cookie);
            assertTrue(cookie.contains("; HttpOnly"), cookie);
            assertFalse(cookie.contains("Domain="), cookie);
        }
        assertTrue(cookies.stream().allMatch(value -> value.startsWith("__Host-")), cookies.toString());
    }

    /** Sign up, follow to the form, sign in and open a page, collecting every Set-Cookie header. */
    static final class SigninJourney {
        static List<String> cookies(HttpClient http, int port) throws Exception {
            String base = "http://localhost:" + port;
            List<String> seen = new ArrayList<>();
            var jar = new java.util.LinkedHashMap<String, String>();
            var form = send(http, HttpRequest.newBuilder(URI.create(base + "/signup")), jar, seen);
            String email = "cookie-" + UUID.randomUUID() + "@example.com";
            // The success message is flashed through the session, which creates the session cookie.
            var signup = send(http, post(base + "/signup", "_csrf=" + csrf(form.body()) + "&name=Cookie&email="
                    + URLEncoder.encode(email, StandardCharsets.UTF_8) + "&password=test-password-1"), jar, seen);
            assertEquals(302, signup.statusCode());
            var signinForm = send(http, HttpRequest.newBuilder(URI.create(base + "/signin")), jar, seen);
            assertTrue(signinForm.body().contains("Account created"), "the session cookie carries the flash message");
            var signin = send(http, post(base + "/signin", "_csrf=" + csrf(signinForm.body()) + "&email="
                    + URLEncoder.encode(email, StandardCharsets.UTF_8) + "&password=test-password-1"), jar, seen);
            assertEquals(302, signin.statusCode());
            var account = send(http, HttpRequest.newBuilder(URI.create(base + "/buyer")), jar, seen);
            assertEquals(200, account.statusCode());
            // The signed-in form token works, and signing out everywhere ends this login.
            var out = send(http, post(base + "/signout-all", "_csrf=" + csrf(account.body())), jar, seen);
            assertEquals(302, out.statusCode());
            assertTrue(out.headers().firstValue("Location").orElse("").endsWith("/signin?signedOutEverywhere"));
            assertEquals(302, send(http, HttpRequest.newBuilder(URI.create(base + "/buyer")), jar, seen).statusCode());
            return seen.stream().filter(value -> !value.contains("Max-Age=0")).toList();
        }

        private static HttpRequest.Builder post(String url, String body) {
            return HttpRequest.newBuilder(URI.create(url))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(body));
        }

        /** Sends with the collected cookies whatever their Secure flag, because the test server speaks plain HTTP. */
        private static HttpResponse<String> send(HttpClient http, HttpRequest.Builder request,
                java.util.Map<String, String> jar, List<String> seen) throws Exception {
            if (!jar.isEmpty()) {
                request.header("Cookie", String.join("; ", jar.entrySet().stream()
                        .map(entry -> entry.getKey() + "=" + entry.getValue()).toList()));
            }
            var response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            for (String header : response.headers().allValues("Set-Cookie")) {
                seen.add(header);
                String[] pair = header.split(";", 2)[0].split("=", 2);
                if (header.contains("Max-Age=0") || pair[1].isEmpty()) jar.remove(pair[0]);
                else jar.put(pair[0], pair[1]);
            }
            return response;
        }

        private static String csrf(String html) {
            var matcher = Pattern.compile("name=\"_csrf\" value=\"([^\"]+)\"").matcher(html);
            assertTrue(matcher.find(), "no CSRF field");
            return matcher.group(1);
        }
    }
}
