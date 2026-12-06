package com.qrpublic.apartment.chat.domain;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigInteger;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECPoint;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * isConfigured() gates both the fan-out and the key handed to the browser, so
 * it
 * has to mean "this pair can actually sign a push" rather than "two strings are
 * filled in".
 * <p>
 * It used to mean the latter. A swapped or truncated pair then reported
 * configured: true with a public key no signature could match, the browser
 * refused to subscribe with InvalidAccessError, and the console blamed the
 * browser - on every engine, identically, which is what made it so misleading.
 */
class AdminPushDomainConfiguredTest {

    private final AdminPushDomain domain = new AdminPushDomain();

    @Test
    void reportsConfiguredForAUsablePair() throws Exception {
        arrange(generate());

        assertThat(domain.isConfigured()).isTrue();
    }

    @Test
    void reportsNotConfiguredWhenTheKeysAreBlank() {
        ReflectionTestUtils.setField(domain, "vapidPublicKey", "");
        ReflectionTestUtils.setField(domain, "vapidPrivateKey", "");

        assertThat(domain.isConfigured()).isFalse();
    }

    @Test
    void reportsNotConfiguredWhenThePairIsSwapped() throws Exception {
        // The likeliest way to end up with keys that are well formed but useless:
        // both values are real, just in the wrong slots.
        KeyPair pair = generate();
        ReflectionTestUtils.setField(domain, "vapidPublicKey", encodePrivate(pair));
        ReflectionTestUtils.setField(domain, "vapidPrivateKey", encodePublic(pair));
        ReflectionTestUtils.setField(domain, "vapidSubject", "mailto:admin@share-link.top");

        assertThat(domain.isConfigured()).isFalse();
    }

    @Test
    void reportsNotConfiguredWhenThePublicKeyIsAFilePath() {
        // Its neighbours in the env file are paths, so this is an easy mistake.
        ReflectionTestUtils.setField(domain, "vapidPublicKey", "/etc/publiclink/vapid.pub");
        ReflectionTestUtils.setField(domain, "vapidPrivateKey", encodeTruncated());

        assertThat(domain.isConfigured()).isFalse();
    }

    private void arrange(KeyPair pair) {
        ReflectionTestUtils.setField(domain, "vapidPublicKey", encodePublic(pair));
        ReflectionTestUtils.setField(domain, "vapidPrivateKey", encodePrivate(pair));
        ReflectionTestUtils.setField(domain, "vapidSubject", "mailto:admin@share-link.top");
    }

    private static KeyPair generate() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        return generator.generateKeyPair();
    }

    /**
     * The 65-byte uncompressed point, base64url, unpadded - what web-push prints.
     */
    private static String encodePublic(KeyPair pair) {
        ECPoint w = ((ECPublicKey) pair.getPublic()).getW();
        byte[] point = new byte[65];
        point[0] = 0x04;
        writeFixed(w.getAffineX(), point, 1);
        writeFixed(w.getAffineY(), point, 33);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(point);
    }

    /** The 32-byte scalar S, base64url, unpadded. */
    private static String encodePrivate(KeyPair pair) {
        BigInteger s = ((ECPrivateKey) pair.getPrivate()).getS();
        byte[] scalar = new byte[32];
        writeFixed(s, scalar, 0);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(scalar);
    }

    private static String encodeTruncated() {
        byte[] scalar = new byte[32];
        scalar[0] = (byte) 0x01;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(scalar);
    }

    /** BigInteger.toByteArray() carries a sign byte, so trim or pad into place. */
    private static void writeFixed(BigInteger value, byte[] target, int offset) {
        byte[] bytes = value.toByteArray();
        int length = Math.min(bytes.length, 32);
        System.arraycopy(bytes, bytes.length - length, target, offset + 32 - length, length);
    }
}
