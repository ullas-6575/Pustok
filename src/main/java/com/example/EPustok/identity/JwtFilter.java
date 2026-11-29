package com.example.EPustok.identity;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.web.filter.OncePerRequestFilter;

public class JwtFilter extends OncePerRequestFilter {
    /** Request attribute set when the presented token was refused: the rest of the request is anonymous. */
    static final String REJECTED_TOKEN = JwtFilter.class.getName() + ".rejectedToken";
    private final JwtService tokens;
    private final UserDetailsService users;
    public JwtFilter(JwtService tokens, UserDetailsService users) { this.tokens=tokens; this.users=users; }
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        String token = tokens.extract(request);
        if (token != null) {
            try {
                var jwt = tokens.validate(token);
                var user = users.loadUserByUsername(jwt.getSubject());
                // Checked on every request, so disabling an account takes effect on existing tokens immediately.
                if (!user.isEnabled()) throw new org.springframework.security.authentication.DisabledException("Account is disabled");
                // Tokens issued before the last disable or role change stay invalid, even after re-enabling.
                if (!(user instanceof AccountPrincipal account) || !Integer.valueOf(account.tokenVersion()).equals(JwtService.versionOf(jwt))) {
                    throw new org.springframework.security.oauth2.jwt.BadJwtException("Token is out of date");
                }
                var context = SecurityContextHolder.createEmptyContext();
                context.setAuthentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
                SecurityContextHolder.setContext(context);
            } catch (org.springframework.security.oauth2.jwt.JwtException | org.springframework.security.core.AuthenticationException ex) {
                SecurityContextHolder.clearContext();
                tokens.cookie(response, "");
                request.setAttribute(REJECTED_TOKEN, Boolean.TRUE);
            }
        }
        chain.doFilter(request,response);
    }
}
