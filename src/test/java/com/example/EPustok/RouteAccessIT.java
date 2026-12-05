package com.example.EPustok;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import com.example.EPustok.support.WebIT;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** docs/routes.md must list exactly the application's routes, with the access the security chain really enforces. */
class RouteAccessIT extends WebIT {

    private static final List<String> ROLES = List.of("BUYER", "MERCHANT", "ADMIN");

    @Autowired List<RequestMappingHandlerMapping> mappings;

    private record Route(String method, String path, String access) {
        String key() {
            return method + " " + path;
        }

        Set<String> allowedRoles() {
            return access.equals("Public") || access.equals("Signed in")
                    ? Set.copyOf(ROLES)
                    : Set.of(access.split(", "));
        }
    }

    private static List<Route> documented() throws IOException {
        String text = Files.readString(Path.of("docs", "routes.md"));
        String table = text.substring(text.indexOf("## Controller routes"), text.indexOf("## Other endpoints"));
        return table.lines()
                .filter(line -> line.matches("\\| (GET|POST|PUT|PATCH|DELETE) \\|.*"))
                .map(line -> line.split("\\|"))
                .map(cells -> new Route(cells[1].trim(), cells[2].trim(), cells[3].trim()))
                .toList();
    }

    @Test void everyControllerRouteIsDocumented() throws IOException {
        Set<String> actual = new TreeSet<>();
        mappings.forEach(mapping -> mapping.getHandlerMethods().forEach((info, handler) -> {
            if (!handler.getBeanType().getPackageName().startsWith("com.example.EPustok")) {
                return;
            }
            info.getMethodsCondition().getMethods().forEach(method ->
                    info.getPatternValues().forEach(path -> actual.add(method.name() + " " + path)));
        }));
        Set<String> listed = new TreeSet<>();
        documented().forEach(route -> listed.add(route.key()));

        assertEquals(actual, listed);
    }

    @Test void securityEnforcesTheDocumentedAccess() throws Exception {
        List<Person> people = List.of(buyer(), seller(), admin());
        List<String> mismatches = new ArrayList<>();
        for (Route route : documented()) {
            MockHttpServletResponse anonymous = call(route, null);
            boolean refused = anonymous.getStatus() == 401 || "/signin".equals(anonymous.getRedirectedUrl());
            boolean api = route.path().startsWith("/api/");
            if (route.access().equals("Public")) {
                // A failed login is legitimately 401, and a successful signup redirects to the signin page.
                if (anonymous.getStatus() == 403 || anonymous.getStatus() >= 500) {
                    mismatches.add(route.key() + ": public route gave anonymous " + anonymous.getStatus());
                }
                continue;
            }
            if (!refused || (api && anonymous.getStatus() != 401)) {
                mismatches.add(route.key() + ": anonymous got " + anonymous.getStatus());
            }
            for (Person person : people) {
                MockHttpServletResponse response = call(route, signedIn(person));
                boolean denied = response.getStatus() == 403 || response.getStatus() == 401
                        // Signing out redirects to the signin page on success.
                        || "/signin".equals(response.getRedirectedUrl());
                boolean allowed = route.allowedRoles().contains(person.role());
                if (allowed == denied) {
                    mismatches.add(route.key() + ": " + person.role() + " got " + response.getStatus()
                            + ", documented " + route.access());
                } else if (allowed && response.getStatus() >= 500) {
                    mismatches.add(route.key() + ": " + person.role() + " is allowed but got " + response.getStatus());
                }
            }
        }
        assertEquals(List.of(), mismatches);
    }

    /** Uses ids that match no record, so an allowed call changes nothing that matters. */
    private MockHttpServletResponse call(Route route, RequestPostProcessor login) throws Exception {
        String url = route.path();
        if (url.contains("orders/{id}")) {
            url = url.replace("{id}", UUID.randomUUID().toString());
        }
        url = url.replaceAll("\\{[A-Za-z]+}", "999999999");
        var request = MockMvcRequestBuilders.request(HttpMethod.valueOf(route.method()), url);
        if (!route.method().equals("GET")) {
            request.with(csrf());
        }
        if (login != null) {
            request.with(login);
        }
        return mvc.perform(request).andReturn().getResponse();
    }
}
