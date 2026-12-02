package com.qrpublic.apartment.news.controller;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Liking is public, so the voter key decides whether one browser can vote
 * twice.
 * These are the rules that keep an anonymous token usable without letting a
 * client write arbitrary values into the news_vote unique key.
 */
class NewsVoterIdentityTest {

    private static final String UUID = "6f1c9a2e-3b44-4c1a-9d7e-0a5b2c8e1f44";

    @Test
    void aSignedInViewerIsKeyedByItsAccountNotItsBrowser() {
        assertEquals("writerA", NewsVoterIdentity.resolve("writerA", UUID));
        assertEquals("writerA", NewsVoterIdentity.resolve(" writerA ", UUID));
    }

    @Test
    void anAnonymousBrowserGetsADevicescopedKey() {
        assertEquals("dev:" + UUID, NewsVoterIdentity.resolve(null, UUID));
        assertEquals("dev:" + UUID, NewsVoterIdentity.resolve("  ", UUID));
    }

    @Test
    void theDeviceNamespaceCanNeverClaimAnAccountRow() {
        // No account can be named dev:<uuid>, so a visitor's vote and a
        // signed-in vote on one post can never collide on the unique key.
        String deviceKey = NewsVoterIdentity.resolve(null, UUID);

        // The token is case-insensitive: the same browser re-mints nothing.
        assertEquals(deviceKey, NewsVoterIdentity.resolve(null, UUID.toUpperCase()));
        // The same uuid presented as an account name stays a different row.
        assertNotEquals(deviceKey, NewsVoterIdentity.resolve(UUID, null));
    }

    @Test
    void onlyARealTokenIsAcceptedAsADeviceId() {
        // The value becomes a unique-key column, so anything that is not the
        // shape the SPA mints is dropped rather than stored.
        assertNull(NewsVoterIdentity.resolve(null, "hunter2"));
        assertNull(NewsVoterIdentity.resolve(null, "dev-1712-alt"));
        assertNull(NewsVoterIdentity.resolve(null, UUID + "-suffix"));
        assertNull(NewsVoterIdentity.resolve(null, ""));
        assertNull(NewsVoterIdentity.resolve(null, null));
    }

    @Test
    void nobodyGetsAKeyAndIsRefusedDownstream() {
        assertNull(NewsVoterIdentity.resolve(null, null));
        assertNull(NewsVoterIdentity.resolve(" ", null));
    }
}
