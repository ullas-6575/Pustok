package com.example.EPustok.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.example.EPustok.support.WebIT;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * The dotless i (U+0131) spelling of an address finds the same account in PostgreSQL (upper() folds it to I), so it
 * must also share that account's sign-in counters. Before, each spelling had counters of its own.
 */
class SignInSpellingIT extends WebIT {

    @Autowired RegistrationService registration;

    @Test void dotlessSpellingSignsInToTheSameAccountAndSharesItsThrottle() throws Exception {
        jdbc.update("delete from identity_rate_limits");
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String plain = "sis." + suffix + "@example.com";
        String dotless = "sıs." + suffix + "@example.com";
        registration.register("Admin", plain, "test-password-1");

        assertEquals(302, signIn(dotless, "test-password-1"), "the dotless spelling is the same account");

        for (int i = 0; i < AuthRateLimiter.ACCOUNT_IP_MAX_FAILURES; i++) {
            assertEquals(200, signIn(plain, "wrong-password-1"));
        }
        assertEquals(429, signIn(dotless, "test-password-1"), "throttled together with the plain address");
        assertEquals(429, signIn(plain, "test-password-1"));
    }

    /** The status of a sign-in form post: 302 when accepted, 200 when the password was refused, 429 when throttled. */
    private int signIn(String email, String password) throws Exception {
        return mvc.perform(post("/signin").with(csrf()).param("email", email).param("password", password))
                .andReturn().getResponse().getStatus();
    }
}
