package com.example.EPustok.identity;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class JwtServiceTest {
    @Test void expiredTokenIsRejected() {
        var key = new javax.crypto.spec.SecretKeySpec(new byte[32], "HmacSHA256");
        var encoder = new org.springframework.security.oauth2.jwt.NimbusJwtEncoder(new com.nimbusds.jose.jwk.source.ImmutableSecret<>(key));
        var now = java.time.Instant.now();
        var claims = org.springframework.security.oauth2.jwt.JwtClaimsSet.builder().issuer("pustok").subject("reader@example.com").id("expired")
                .issuedAt(now.minusSeconds(7200)).expiresAt(now.minusSeconds(3600)).build();
        String expired = encoder.encode(org.springframework.security.oauth2.jwt.JwtEncoderParameters.from(
                org.springframework.security.oauth2.jwt.JwsHeader.with(org.springframework.security.oauth2.jose.jws.MacAlgorithm.HS256).build(), claims)).getTokenValue();
        assertThrows(JwtException.class, () -> tokens.validate(expired));
    }
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final JwtService tokens = new JwtService(java.util.Base64.getEncoder().encodeToString(new byte[32]),false,jdbc);
    @Test void signedTokenContainsSubjectAndExpiry() {
        String token=tokens.issue("reader@example.com");
        var jwt=tokens.validate(token);
        assertEquals("reader@example.com",jwt.getSubject());
        assertNotNull(jwt.getId());
        assertEquals(3600,java.time.Duration.between(jwt.getIssuedAt(),jwt.getExpiresAt()).toSeconds());
    }
    @Test void modifiedSignatureIsRejected() {
        String token=tokens.issue("reader@example.com");
        String[] parts=token.split("\\.");
        parts[2]=(parts[2].startsWith("A") ? "B" : "A")+parts[2].substring(1);
        assertThrows(JwtException.class,()->tokens.validate(String.join(".",parts)));
    }
    @Test void revokedTokenIsRejected() {
        String token=tokens.issue("reader@example.com");
        String id=tokens.validate(token).getId();
        when(jdbc.queryForObject(anyString(),eq(Boolean.class),eq(id))).thenReturn(true);
        assertThrows(JwtException.class,()->tokens.validate(token));
    }
    @Test void logoutRevokesBothBearerAndCookieTokens() {
        String headerToken=tokens.issue("reader@example.com");
        String cookieToken=tokens.issue("reader@example.com");
        String headerId=tokens.validate(headerToken).getId();
        String cookieId=tokens.validate(cookieToken).getId();
        var request=new org.springframework.mock.web.MockHttpServletRequest();
        request.addHeader("Authorization","Bearer "+headerToken);
        request.setCookies(new jakarta.servlet.http.Cookie(JwtService.COOKIE,cookieToken));
        tokens.logout(request,new org.springframework.mock.web.MockHttpServletResponse());
        verify(jdbc).update(anyString(),eq(headerId),any(java.sql.Timestamp.class));
        verify(jdbc).update(anyString(),eq(cookieId),any(java.sql.Timestamp.class));
    }
    @Test void secureFlagIsPassedThroughToCookieSettings() {
        assertFalse(new JwtService(java.util.Base64.getEncoder().encodeToString(new byte[32]),false,jdbc).isSecureCookie());
        assertTrue(new JwtService(java.util.Base64.getEncoder().encodeToString(new byte[32]),true,jdbc).isSecureCookie());
    }
    @Test void secureCookiesCarryTheHostPrefixAndMeetItsConditions() {
        var secure=new JwtService(java.util.Base64.getEncoder().encodeToString(new byte[32]),true,jdbc);
        var response=new org.springframework.mock.web.MockHttpServletResponse();
        secure.cookie(response,"value");
        String header=response.getHeader("Set-Cookie");
        assertTrue(header.startsWith("__Host-PUSTOK_TOKEN=value"), header);
        assertTrue(header.contains("; Path=/;") && header.contains("; Secure") && header.contains("; HttpOnly"), header);
        assertFalse(header.contains("Domain"), header);
        var removal=new org.springframework.mock.web.MockHttpServletResponse();
        secure.cookie(removal,"");
        assertTrue(removal.getHeader("Set-Cookie").startsWith("__Host-PUSTOK_TOKEN=;"));
        assertTrue(removal.getHeader("Set-Cookie").contains("Max-Age=0"));
        assertTrue(removal.getHeader("Set-Cookie").contains("; Secure"));
        assertEquals("__Host-PUSTOK_CSRF",new JwtCsrfTokenRepository(secure).cookieName());
    }
    @Test void secureModeIgnoresAnUnprefixedCookie() {
        var secure=new JwtService(java.util.Base64.getEncoder().encodeToString(new byte[32]),true,jdbc);
        var request=new org.springframework.mock.web.MockHttpServletRequest();
        request.setCookies(new jakarta.servlet.http.Cookie(JwtService.COOKIE,"planted"));
        assertNull(secure.extract(request));
        request.setCookies(new jakarta.servlet.http.Cookie(JwtService.COOKIE,"planted"),
                new jakarta.servlet.http.Cookie("__Host-PUSTOK_TOKEN","own"));
        assertEquals("own",secure.extract(request));
    }
    @Test void localHttpKeepsPlainCookieNamesWithoutSecure() {
        var response=new org.springframework.mock.web.MockHttpServletResponse();
        tokens.cookie(response,"value");
        assertTrue(response.getHeader("Set-Cookie").startsWith("PUSTOK_TOKEN=value"));
        assertFalse(response.getHeader("Set-Cookie").contains("Secure"));
        assertEquals("PUSTOK_CSRF",new JwtCsrfTokenRepository(tokens).cookieName());
    }
    @Test void tokenCarriesTheStoredVersion() {
        when(jdbc.queryForList(anyString(),eq(Integer.class),eq("reader@example.com"))).thenReturn(java.util.List.of(3));
        assertEquals(3,JwtService.versionOf(tokens.validate(tokens.issue("reader@example.com"))));
    }
    @Test void csrfValueIsStableForATokenAndDiffersBetweenSecrets() {
        byte[] other=new byte[32]; other[0]=1;
        var otherService=new JwtService(java.util.Base64.getEncoder().encodeToString(other),false,jdbc);
        assertEquals(tokens.formCsrfToken("a.b.c"),tokens.formCsrfToken("a.b.c"));
        assertNotEquals(tokens.formCsrfToken("a.b.c"),tokens.formCsrfToken("a.b.d"));
        assertNotEquals(tokens.formCsrfToken("a.b.c"),otherService.formCsrfToken("a.b.c"));
    }
}
