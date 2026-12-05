package com.example.EPustok.identity;

import java.util.*;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.*;
import org.springframework.security.core.userdetails.*;
import org.springframework.security.crypto.password.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import jakarta.servlet.http.Cookie;

@SpringJUnitConfig(JwtAccessTest.Config.class)
@WebAppConfiguration
class JwtAccessTest {
    @Configuration @EnableWebMvc @Import(SecurityConfig.class)
    static class Config {
        @Bean UserRepository users() { return mock(UserRepository.class); }
        @Bean JdbcTemplate jdbc() { return mock(JdbcTemplate.class); }
        @Bean JwtService tokens(JdbcTemplate jdbc) { return new JwtService(Base64.getEncoder().encodeToString(new byte[32]),false,jdbc); }
        @Bean RegistrationService registration(UserRepository users,PasswordEncoder encoder) { return new RegistrationService(users,encoder); }
        @Bean InMemoryRateLimitStore rateLimits() { return new InMemoryRateLimitStore(); }
        @Bean AuthRateLimiter authRateLimiter(InMemoryRateLimitStore store) { return new AuthRateLimiter(store,AuthRateLimiterTest.SECRET); }
        @Bean AuthApiController auth(AuthenticationManager manager,JwtService jwt,RegistrationService registration,AuthRateLimiter limiter) { return new AuthApiController(manager,jwt,registration,limiter); }
        @Bean AdminService adminService(UserRepository users,JdbcTemplate jdbc) { return new AdminService(users,jdbc); }
        @Bean AdminApiController adminApi(AdminService admin) { return new AdminApiController(admin); }
        @Bean Probe probe() { return new Probe(); }
    }
    @RestController static class Probe {
        @GetMapping("/seller/probe") String seller() { return "seller"; }
        @GetMapping("/buyer/probe") String buyer() { return "buyer"; }
        @GetMapping({"/seller/orders", "/seller/orders/probe"}) String shipments() { return "orders"; }
        @GetMapping("/actuator/health") String health() { return "up"; }
        @GetMapping({"/actuator", "/actuator/env", "/actuator/healthz"}) String management() { return "internal"; }
        @GetMapping({"/actuator/prometheus", "/actuator/prometheus/names"}) String metrics() { return "metrics"; }
    }
    @Autowired WebApplicationContext context;
    @Autowired UserRepository users;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService tokens;
    @Autowired PasswordEncoder passwords;
    @Autowired InMemoryRateLimitStore rateLimits;
    @Autowired JwtCsrfTokenRepository csrfTokens;
    MockMvc mvc;
    @BeforeEach void setup() {
        reset(users,jdbc);
        rateLimits.clear();
        for(Role role:Role.values()) {
            User user=new User(role.name(),role.name().toLowerCase()+"@example.com",passwords.encode("correct-password"));
            if(role==Role.MERCHANT) user.grantRole(role); else user.replaceRoles(EnumSet.of(role));
            when(users.findByEmailIgnoreCase(user.getEmail())).thenReturn(Optional.of(user));
        }
        when(users.findAll(any(org.springframework.data.domain.Pageable.class))).thenReturn(org.springframework.data.domain.Page.empty());
        mvc=MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }
    @Test void bearerRoleBoundariesAndAnonymousRejection() throws Exception {
        mvc.perform(get("/api/admin/users")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/users").header("Authorization","Bearer "+tokens.issue("buyer@example.com"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/users").header("Authorization","Bearer "+tokens.issue("admin@example.com"))).andExpect(status().isOk());
        mvc.perform(get("/seller/probe").header("Authorization","Bearer "+tokens.issue("seller@example.com"))).andExpect(status().isOk());
        mvc.perform(get("/seller/probe").header("Authorization","Bearer "+tokens.issue("buyer@example.com"))).andExpect(status().isForbidden());
        mvc.perform(get("/buyer/probe").header("Authorization","Bearer "+tokens.issue("buyer@example.com"))).andExpect(status().isOk());
    }
    @org.springframework.test.annotation.DirtiesContext(methodMode=org.springframework.test.annotation.DirtiesContext.MethodMode.BEFORE_METHOD)
    @Test void browserCsrfCookieSurvivesWithoutHttpSession() throws Exception {
        var page=mvc.perform(get("/api/auth/csrf")).andExpect(status().isOk()).andReturn();
        var cookie=page.getResponse().getCookie("PUSTOK_CSRF");
        assertNotNull(cookie);
        var authCookie = new Cookie(JwtService.COOKIE,tokens.issue("buyer@example.com"));
        var authenticated = mvc.perform(get("/api/auth/csrf").cookie(authCookie)).andExpect(status().isOk()).andReturn();
        String token = ((org.springframework.security.web.csrf.CsrfToken)authenticated.getRequest().getAttribute("_csrf")).getToken();
        mvc.perform(post("/api/auth/logout").cookie(authCookie).param("_csrf",token)).andExpect(status().isOk());
        mvc.perform(post("/api/auth/logout").cookie(authCookie).param("_csrf","wrong-token")).andExpect(status().isForbidden());

    }
    @Test void sellerCannotReapplyForSellerAccess() throws Exception {
        mvc.perform(get("/buyer/seller-application").header("Authorization","Bearer "+tokens.issue("seller@example.com"))).andExpect(status().isForbidden());
    }
    @Test void aSellerHoldsBuyerTooAndAPlainBuyerMayApply() throws Exception {
        String seller="Bearer "+tokens.issue("seller@example.com");
        mvc.perform(get("/api/auth/me").header("Authorization",seller)).andExpect(status().isOk())
                .andExpect(jsonPath("$.authorities[*].authority").value(org.hamcrest.Matchers.containsInAnyOrder("ROLE_BUYER","ROLE_MERCHANT")));
        mvc.perform(get("/buyer/probe").header("Authorization",seller)).andExpect(status().isOk());
        // No handler in this context: 404 shows the security chain let the request through.
        mvc.perform(get("/buyer/seller-application").header("Authorization","Bearer "+tokens.issue("buyer@example.com"))).andExpect(status().isNotFound());
        mvc.perform(get("/buyer/seller-application").header("Authorization","Bearer "+tokens.issue("admin@example.com"))).andExpect(status().isForbidden());
        mvc.perform(get("/buyer/seller-application")).andExpect(status().isFound()).andExpect(redirectedUrl("/signin"));
    }
    @Test void prometheusMetricsAreForAdminsOnly() throws Exception {
        for (String path : List.of("/actuator/prometheus", "/actuator/prometheus/names")) {
            mvc.perform(get(path)).andExpect(status().isFound()).andExpect(redirectedUrl("/signin"));
            mvc.perform(get(path).header("Authorization","Bearer "+tokens.issue("buyer@example.com"))).andExpect(status().isForbidden());
            mvc.perform(get(path).header("Authorization","Bearer "+tokens.issue("seller@example.com"))).andExpect(status().isForbidden());
            mvc.perform(get(path).header("Authorization","Bearer "+tokens.issue("admin@example.com"))).andExpect(status().isOk());
        }
    }
    @Test void adminRoleAndSignOutApiIsForAdminsOnly() throws Exception {
        for (String token : List.of(tokens.issue("buyer@example.com"), tokens.issue("seller@example.com"))) {
            mvc.perform(put("/api/admin/users/7/roles").header("Authorization","Bearer "+token).contentType("application/json").content("{\"roles\":[\"BUYER\"]}")).andExpect(status().isForbidden());
            mvc.perform(post("/api/admin/users/7/signout").header("Authorization","Bearer "+token)).andExpect(status().isForbidden());
        }
        String admin="Bearer "+tokens.issue("admin@example.com");
        mvc.perform(post("/api/admin/users/7/signout").header("Authorization",admin)).andExpect(status().isNotFound());
        for (String body : List.of("{}", "{\"roles\":[]}", "{\"roles\":[null]}", "{\"roles\":[\"ROOT\"]}")) {
            mvc.perform(put("/api/admin/users/7/roles").header("Authorization",admin).contentType("application/json").content(body)).andExpect(status().isBadRequest());
        }
        verify(jdbc,never()).update(org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.eq(7L));
    }
    @Test void cookieAuthRequiresCsrfAndLogoutRevokesToken() throws Exception {
        String token=tokens.issue("buyer@example.com");
        String id=tokens.validate(token).getId();
        mvc.perform(get("/api/auth/me").cookie(new Cookie(JwtService.COOKIE,token))).andExpect(status().isOk());
        mvc.perform(post("/api/auth/logout").cookie(new Cookie(JwtService.COOKIE,token))).andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/logout").cookie(new Cookie(JwtService.COOKIE,token)).with(csrf())).andExpect(status().isOk());
        verify(jdbc).update(anyString(),eq(id),any(java.sql.Timestamp.class));
        when(jdbc.queryForObject(anyString(),eq(Boolean.class),eq(id))).thenReturn(true);
        mvc.perform(get("/api/auth/me").header("Authorization","Bearer "+token)).andExpect(status().isUnauthorized());
    }
    @Test void loginChecksPasswordAndTokenWorks() throws Exception {
        mvc.perform(post("/api/auth/login").with(csrf()).contentType("application/json").content("{\"email\":\"buyer@example.com\",\"password\":\"wrong\"}")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/login").with(csrf()).contentType("application/json").content("{\"email\":\"buyer@example.com\",\"password\":\"correct-password\"}")).andExpect(status().isOk()).andExpect(jsonPath("$.tokenType").value("Bearer"));
        mvc.perform(get("/api/auth/me").header("Authorization","Bearer invalid")).andExpect(status().isUnauthorized());
    }
    @Test void signupCannotRequestAdminRole() throws Exception {
        when(users.saveAndFlush(any(User.class))).thenAnswer(invocation->{
            User user=invocation.getArgument(0);
            assertEquals(EnumSet.of(Role.BUYER),user.getRoles());
            var field=User.class.getDeclaredField("id"); field.setAccessible(true);field.set(user,99L);return user;
        });
        mvc.perform(post("/api/auth/register").with(csrf()).contentType("application/json").content("{\"name\":\"Reader\",\"email\":\"new@example.com\",\"password\":\"password123\",\"role\":\"ADMIN\"}")).andExpect(status().isCreated()).andExpect(jsonPath("$.roles.length()").value(1)).andExpect(jsonPath("$.roles[0]").value("BUYER"));
    }
    @Test void roleChangeTakesEffectForExistingJwt() throws Exception {
        String token=tokens.issue("buyer@example.com");
        User user=users.findByEmailIgnoreCase("buyer@example.com").orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        user.grantRole(Role.MERCHANT);
        mvc.perform(get("/seller/probe").header("Authorization","Bearer "+token)).andExpect(status().isOk());
        mvc.perform(get("/buyer/probe").header("Authorization","Bearer "+token)).andExpect(status().isOk());
    }
    @Test void disabledAccountLosesExistingTokenAndCannotLogin() throws Exception {
        String token=tokens.issue("buyer@example.com");
        User user=users.findByEmailIgnoreCase("buyer@example.com").orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        mvc.perform(get("/api/auth/me").header("Authorization","Bearer "+token)).andExpect(status().isOk());
        user.setEnabled(false);
        mvc.perform(get("/api/auth/me").header("Authorization","Bearer "+token)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/login").with(csrf()).contentType("application/json").content("{\"email\":\"buyer@example.com\",\"password\":\"correct-password\"}")).andExpect(status().isUnauthorized());
    }

    private static void setVersion(User user, int version) {
        try {
            var field = User.class.getDeclaredField("tokenVersion");
            field.setAccessible(true);
            field.setInt(user, version);
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    @Test void tokenWithAnOlderVersionStaysDeadAfterTheAccountIsEnabledAgain() throws Exception {
        String token=tokens.issue("buyer@example.com");
        User user=users.findByEmailIgnoreCase("buyer@example.com").orElseThrow();
        // What the database trigger does on disable; enabling again leaves the version where it is.
        user.setEnabled(false); setVersion(user,1); user.setEnabled(true);
        mvc.perform(get("/api/auth/me").header("Authorization","Bearer "+token)).andExpect(status().isUnauthorized());
    }
    @Test void loginIssuesATokenForTheCurrentVersion() throws Exception {
        setVersion(users.findByEmailIgnoreCase("buyer@example.com").orElseThrow(), 4);
        String body=mvc.perform(post("/api/auth/login").with(csrf()).contentType("application/json").content("{\"email\":\"buyer@example.com\",\"password\":\"correct-password\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String token=com.jayway.jsonpath.JsonPath.read(body,"$.accessToken");
        assertEquals(4,JwtService.versionOf(tokens.validate(token)));
        mvc.perform(get("/api/auth/me").header("Authorization","Bearer "+token)).andExpect(status().isOk());
    }
    // csrf() in other tests swaps the filter's token repository, so this one needs a fresh context.
    @org.springframework.test.annotation.DirtiesContext(methodMode=org.springframework.test.annotation.DirtiesContext.MethodMode.BEFORE_METHOD)
    @Test void csrfValueDependsOnTheServerSecret() throws Exception {
        String jwt=tokens.issue("buyer@example.com");
        var request=new org.springframework.mock.web.MockHttpServletRequest();
        request.setCookies(new Cookie(JwtService.COOKIE,jwt));
        String unkeyed=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(("pustok-form-csrf:"+jwt).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        String expected=csrfTokens.loadToken(request).getToken();
        assertEquals(tokens.formCsrfToken(jwt),expected);
        assertNotEquals(unkeyed,expected);
        // The page value is masked by Spring Security and is accepted for this cookie only.
        var page=mvc.perform(get("/api/auth/csrf").cookie(new Cookie(JwtService.COOKIE,jwt))).andReturn();
        String masked=((org.springframework.security.web.csrf.CsrfToken)page.getRequest().getAttribute("_csrf")).getToken();
        mvc.perform(post("/api/auth/logout").cookie(new Cookie(JwtService.COOKIE,tokens.issue("seller@example.com"))).param("_csrf",masked)).andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/logout").cookie(new Cookie(JwtService.COOKIE,jwt)).param("_csrf",masked)).andExpect(status().isOk());
    }
    @Test void responsesCarryContentSecurityAndReferrerPolicies() throws Exception {
        mvc.perform(get("/api/auth/csrf"))
                .andExpect(header().string("Content-Security-Policy", SecurityConfig.CONTENT_SECURITY_POLICY))
                .andExpect(header().string("Referrer-Policy", "same-origin"))
                .andExpect(header().string("X-Frame-Options", "DENY"));
    }
    /** Spelled out here, so that weakening the constant also fails a test. */
    @Test void theContentSecurityPolicyAllowsNoInlineOrEvaluatedCode() throws Exception {
        for (String path : List.of("/api/auth/csrf", "/signin", "/css/base.css", "/swagger-ui/index.html")) {
            mvc.perform(get(path)).andExpect(header().string("Content-Security-Policy",
                    "default-src 'self'; script-src 'self'; style-src 'self' https://fonts.googleapis.com; "
                            + "font-src 'self' https://fonts.gstatic.com; img-src 'self' data:; connect-src 'self'; "
                            + "object-src 'none'; base-uri 'self'; form-action 'self'; frame-ancestors 'none'"));
        }
    }
    @Test void onlyTheHealthEndpointIsAnonymousUnderActuator() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        for (String path : List.of("/actuator", "/actuator/env", "/actuator/healthz")) {
            mvc.perform(get(path)).andExpect(status().isFound()).andExpect(redirectedUrl("/signin"));
        }
    }
    @Test void sellerOrderPagesAreOpenToBuyersAndSellersButTheRestOfSellerIsNot() throws Exception {
        for (String path : List.of("/seller/orders", "/seller/orders/probe")) {
            mvc.perform(get(path).header("Authorization","Bearer "+tokens.issue("buyer@example.com"))).andExpect(status().isOk());
            mvc.perform(get(path).header("Authorization","Bearer "+tokens.issue("seller@example.com"))).andExpect(status().isOk());
            mvc.perform(get(path).header("Authorization","Bearer "+tokens.issue("admin@example.com"))).andExpect(status().isForbidden());
            mvc.perform(get(path)).andExpect(status().isFound());
        }
        mvc.perform(get("/seller/probe").header("Authorization","Bearer "+tokens.issue("buyer@example.com"))).andExpect(status().isForbidden());
    }
}
