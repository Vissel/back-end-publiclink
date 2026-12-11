package com.qrpublic.apartment.service.generating;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Read paths that deliberately tolerate an expired link (a seller reviewing a
 * past environment) used to 500: the guard accepted the expired token and then
 * the strict claim extraction threw ExpiredJwtException one line later. The
 * expiry-tolerant variants must read the claims that exception still carries,
 * while still refusing a tampered token.
 */
class JwtServiceExpiryTolerantTest {

    private static final String KEY = "0123456789abcdef0123456789abcdef0123456789abcdef";

    private JwtService jwtService;

    @BeforeEach
    void setUp() {
        jwtService = new JwtService();
        ReflectionTestUtils.setField(jwtService, "secretKey", KEY);
    }

    private String tokenExpiringAt(Date expiry) {
        return Jwts.builder()
                .setSubject("req-uuid-1")
                .claim("username", "seller01")
                .setIssuedAt(new Date(expiry.getTime() - 60_000L))
                .setExpiration(expiry)
                .signWith(Keys.hmacShaKeyFor(KEY.getBytes(StandardCharsets.UTF_8)), SignatureAlgorithm.HS256)
                .compact();
    }

    @Test
    void strictExtractionThrowsForAnExpiredTokenButTheTolerantOneReadsItsClaims() {
        String expired = tokenExpiringAt(new Date(System.currentTimeMillis() - 86_400_000L));

        // This is what produced the 500.
        assertThatThrownBy(() -> jwtService.extractClaims(expired))
                .isInstanceOf(ExpiredJwtException.class);

        Claims claims = jwtService.extractClaimsAllowExpired(expired);
        assertThat(claims.getSubject()).isEqualTo("req-uuid-1");
        assertThat(jwtService.extractClaimByKeyAllowExpired(expired, "username")).isEqualTo("seller01");
    }

    @Test
    void aLiveTokenStillReadsIdenticallyThroughBothVariants() {
        String live = tokenExpiringAt(new Date(System.currentTimeMillis() + 600_000L));

        assertThat(jwtService.extractClaimByKeyAllowExpired(live, "username")).isEqualTo("seller01");
        assertThat(jwtService.extractClaimByKey(live, "username")).isEqualTo("seller01");
    }

    @Test
    void aTamperedTokenIsStillRejectedRatherThanReadLeniently() {
        String live = tokenExpiringAt(new Date(System.currentTimeMillis() + 600_000L));
        // flip the signature's last character
        char last = live.charAt(live.length() - 1);
        String tampered = live.substring(0, live.length() - 1) + (last == 'A' ? 'B' : 'A');

        assertThatThrownBy(() -> jwtService.extractClaimsAllowExpired(tampered))
                .isNotInstanceOf(ExpiredJwtException.class);
    }
}
