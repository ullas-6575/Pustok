package com.example.EPustok.identity;

import org.springframework.boot.web.servlet.ServletContextInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The short-lived HTTP session (flash messages) follows the other cookies: when cookies are Secure it is renamed with
 * the __Host- prefix. With Secure off, for local HTTP, the container's defaults stay.
 */
@Configuration
class SessionCookieConfig {
    static final String SESSION_COOKIE = "PUSTOK_SESSION";

    @Bean
    ServletContextInitializer hostPrefixedSessionCookie(JwtService tokens) {
        return servletContext -> {
            if (!tokens.isSecureCookie()) return;
            var cookie = servletContext.getSessionCookieConfig();
            cookie.setName(tokens.cookieName(SESSION_COOKIE));
            cookie.setSecure(true);
            cookie.setHttpOnly(true);
            cookie.setPath("/");
        };
    }
}
