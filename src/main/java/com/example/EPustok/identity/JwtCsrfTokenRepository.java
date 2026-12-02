package com.example.EPustok.identity;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.web.csrf.*;

/**
 * Authenticated forms use a token bound to the existing HttpOnly JWT cookie, keyed with the server secret. Once
 * JwtFilter has refused that cookie, a page rendered by the same request gets the anonymous token instead, because the
 * cookie is being cleared and the next submission will arrive without it.
 */
public final class JwtCsrfTokenRepository implements CsrfTokenRepository {
    static final String COOKIE = "PUSTOK_CSRF";
    private final CookieCsrfTokenRepository anonymous = new CookieCsrfTokenRepository();
    private final JwtService tokens;
    public JwtCsrfTokenRepository(JwtService tokens) {
        this.tokens = tokens;
        boolean secureCookie = tokens.isSecureCookie();
        anonymous.setCookieName(cookieName());
        anonymous.setCookiePath("/");
        anonymous.setCookieCustomizer(cookie -> cookie.secure(secureCookie).sameSite("Lax").path("/"));
    }
    /** Name of the anonymous CSRF cookie, with the __Host- prefix under the same rule as the token cookie. */
    String cookieName() { return tokens.cookieName(COOKIE); }
    private String jwt(HttpServletRequest request) {
        if (request.getAttribute(JwtFilter.REJECTED_TOKEN) != null) return null;
        if (request.getCookies() != null) for (var cookie : request.getCookies())
            if (tokens.cookieName().equals(cookie.getName()) && !cookie.getValue().isBlank()) return cookie.getValue();
        return null;
    }
    private CsrfToken bound(String jwt) {
        return new DefaultCsrfToken("X-CSRF-TOKEN", "_csrf", tokens.formCsrfToken(jwt));
    }
    @Override public CsrfToken generateToken(HttpServletRequest request) {
        String jwt = jwt(request); return jwt == null ? anonymous.generateToken(request) : bound(jwt);
    }
    @Override public CsrfToken loadToken(HttpServletRequest request) {
        String jwt = jwt(request); return jwt == null ? anonymous.loadToken(request) : bound(jwt);
    }
    @Override public void saveToken(CsrfToken token, HttpServletRequest request, HttpServletResponse response) {
        if (jwt(request) == null) anonymous.saveToken(token, request, response);
    }
}
