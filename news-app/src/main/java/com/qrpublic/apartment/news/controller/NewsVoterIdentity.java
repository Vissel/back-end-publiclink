package com.qrpublic.apartment.news.controller;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Turns the two identity headers a public news request may carry into the one
 * key {@code news_vote} dedupes on.
 *
 * <p>
 * A signed-in visitor is keyed by the gateway-forwarded {@code X-User-ID},
 * which
 * the gateway strips from inbound requests and re-attaches only from a
 * validated
 * JWT, so it cannot be forged. An anonymous visitor is keyed by
 * {@code X-Device-Id}, a {@code crypto.randomUUID()} the SPA mints once and
 * keeps
 * in localStorage. That header is NOT gateway-issued — the gateway forwards it
 * untouched — so it carries exactly the trust of the browser that stored it:
 * clearing site data (or spoofing the header) lets that visitor vote again.
 * This
 * is deliberate; the alternative, counting every click with no key at all,
 * would
 * let one refresh add unlimited votes to a post.
 *
 * <p>
 * The device prefix matters twice over: it keeps a voter token out of the
 * username namespace (no account can ever be named {@code dev:…}, so a
 * signed-in
 * vote and an anonymous one cannot collide), and it makes the anonymous rows
 * recognisable when auditing the tally.
 *
 * <p>
 * Posts and comments do NOT use this: authoring needs a real account, so those
 * paths keep reading {@code X-User-ID} alone.
 */
final class NewsVoterIdentity {

    /** Browser-minted anonymous voter token. */
    static final String DEVICE_HEADER = "X-Device-Id";

    private static final String DEVICE_PREFIX = "dev:";

    /**
     * Strict UUID shape. Anything else is discarded rather than stored, because
     * the value becomes a unique-key column in {@code news_vote} and an arbitrary
     * client string there would be both an overflow risk and an identity guesser.
     */
    private static final Pattern DEVICE_TOKEN = Pattern.compile(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

    private NewsVoterIdentity() {
    }

    /**
     * The vote key for one request, or {@code null} when the visitor has no
     * verifiable identity — which leaves the write to be refused downstream.
     */
    static String resolve(String callerUsername, String deviceId) {
        if (callerUsername != null && !callerUsername.isBlank()) {
            return callerUsername.trim();
        }
        if (deviceId == null) {
            return null;
        }
        String token = deviceId.trim();
        if (!DEVICE_TOKEN.matcher(token).matches()) {
            return null;
        }
        return DEVICE_PREFIX + token.toLowerCase(Locale.ROOT);
    }
}
