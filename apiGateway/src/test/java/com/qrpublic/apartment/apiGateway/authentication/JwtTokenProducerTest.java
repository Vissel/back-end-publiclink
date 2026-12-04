package com.qrpublic.apartment.apiGateway.authentication;

import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The shared, cross-tab session makes two refreshes of the same account
 * possible in
 * the same second, and the browser-side logout revokes a refresh token by its
 * value.
 * Without a unique id, JWTs minted for one username within one second are
 * byte-identical
 * (same subject, iat, exp, signature), so revoking one could wipe a sibling
 * session. Each
 * refresh token now carries a random jti so every issued token is distinct and
 * separately
 * revocable.
 */
class JwtTokenProducerTest {

    private JwtTokenProducer producer;

    @BeforeEach
    void setUp() {
        producer = new JwtTokenProducer();
        byte[] raw = new byte[48];
        new Random(42L).nextBytes(raw);
        ReflectionTestUtils.setField(producer, "secretKey", java.util.Base64.getEncoder().encodeToString(raw));
        ReflectionTestUtils.setField(producer, "accessExpiration", 3_600_000L);
        ReflectionTestUtils.setField(producer, "refreshExpiration", 86_400_000L);
    }

    @Test
    void refreshTokensMintedInTheSameSecondAreDistinctAndTaggedWithUniqueIds() {
        String first = producer.generateRefreshToken("user01");
        String second = producer.generateRefreshToken("user01");

        assertThat(first).isNotEqualTo(second);
        String jtiFirst = producer.extractClaims(first).getId();
        String jtiSecond = producer.extractClaims(second).getId();
        assertThat(jtiFirst).isNotBlank();
        assertThat(jtiSecond).isNotBlank();
        assertThat(jtiFirst).isNotEqualTo(jtiSecond);
        assertThat(producer.validateRefreshToken(first).block()).isTrue();
    }

    @Test
    void accessTokenStillCarriesTheFullRoleSetAndValidates() {
        String token = producer.generateToken("user01", List.of("SELLER", "WRITER"));

        Claims claims = producer.extractClaims(token);
        assertThat(claims.getSubject()).isEqualTo("user01");
        assertThat(producer.getRolesFromToken(token).block()).containsExactly("SELLER", "WRITER");
        assertThat(producer.isTokenValid(token)).isTrue();
    }
}
