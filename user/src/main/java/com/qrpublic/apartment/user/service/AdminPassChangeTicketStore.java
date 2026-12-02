package com.qrpublic.apartment.user.service;

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;

/**
 * Short-lived store for the local admin password-change tickets.
 *
 * In-memory on purpose: this module has no Redis (only apiGateway does), the
 * entries live for about a minute, and the endpoints are reachable from the
 * server itself, so a cache service would add a dependency and a failure mode
 * without adding durability anyone needs.
 *
 * Three rules the flow depends on:
 * <ul>
 * <li>one live ticket per account - a re-issue replaces the previous code, so a
 * mailbox never holds several "valid" codes of unclear precedence;</li>
 * <li>single use - {@link #consume} removes the entry atomically, so a replayed
 * request cannot reuse a ticket;</li>
 * <li>three wrong codes kill the ticket, and the raw code never sits in the
 * heap - only its SHA-256 digest.</li>
 * </ul>
 */
@Slf4j
@Component
public class AdminPassChangeTicketStore {

    /** Wrong codes tolerated before the ticket is dropped. */
    private static final int MAX_OTP_FAILURES = 3;

    /** How long an issued code stays redeemable. */
    @Value("${admin.passchange.ticket-ttl-seconds:60}")
    private int ttlSeconds;

    /** Floor between two requests, so a local loop cannot flood the mailbox. */
    @Value("${admin.passchange.reissue-cooldown-seconds:10}")
    private int reissueCooldownSeconds;

    private final Map<String, Ticket> tickets = new ConcurrentHashMap<>();

    /** Injectable clock so the TTL is testable without sleeping. */
    private LongSupplier clock = System::currentTimeMillis;

    void setClock(LongSupplier clock) {
        this.clock = clock;
    }

    public int getTtlSeconds() {
        return ttlSeconds;
    }

    /**
     * Digest handed to {@link #put}. Kept here so a caller cannot accidentally
     * store a plaintext code.
     */
    public static String hashOtp(String otp) {
        if (StringUtils.isBlank(otp)) {
            throw new IllegalArgumentException("otp must not be blank");
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return toHex(digest.digest(otp.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            // SHA-256 is required of every JVM; unreachable in practice.
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /**
     * Registers a code for an account, replacing any ticket still outstanding
     * for it and dropping expired entries on the way in.
     */
    public void put(String ticket, String userName, String otpSha256) {
        long now = clock.getAsLong();
        tickets.entrySet().removeIf(entry -> entry.getValue().isExpired(now));
        tickets.entrySet().removeIf(entry -> entry.getValue().userName.equals(userName));
        tickets.put(ticket, new Ticket(userName, otpSha256, now + ttlSeconds * 1000L, now));
        log.debug("Password-change ticket stored for user [{}], TTL {}s", userName, ttlSeconds);
    }

    /**
     * Whether a live ticket exists for this account and code. Checked before the
     * code itself so an unknown or expired id never reports "wrong code", which
     * would leak which ticket ids are real.
     */
    public boolean hasLiveTicket(String ticket, String userName) {
        if (StringUtils.isBlank(ticket)) {
            return false;
        }
        Ticket stored = tickets.get(ticket);
        return stored != null && !stored.isExpired(clock.getAsLong()) && stored.userName.equals(userName);
    }

    /**
     * Non-destructive check, so a mistyped code leaves the ticket alive for the
     * remaining attempts.
     */
    public boolean matchesOtp(String ticket, String userName, String otp) {
        if (StringUtils.isBlank(ticket) || StringUtils.isBlank(otp)) {
            return false;
        }
        Ticket stored = tickets.get(ticket);
        if (stored == null || stored.isExpired(clock.getAsLong()) || !stored.userName.equals(userName)) {
            return false;
        }
        return MessageDigest.isEqual(stored.otpSha256.getBytes(StandardCharsets.UTF_8),
                hashOtp(otp).getBytes(StandardCharsets.UTF_8));
    }

    /** Counts a wrong code; the ticket dies on the third failure. */
    public void recordOtpFailure(String ticket) {
        Ticket stored = tickets.get(ticket);
        if (stored == null) {
            return;
        }
        int failures = stored.otpFailures.incrementAndGet();
        if (failures >= MAX_OTP_FAILURES) {
            tickets.remove(ticket);
            log.warn("Password-change ticket for user [{}] discarded after {} failed codes",
                    stored.userName, failures);
        }
    }

    /** Redeems the ticket: single use, and re-checked against expiry. */
    public boolean consume(String ticket, String userName) {
        if (StringUtils.isBlank(ticket)) {
            return false;
        }
        Ticket removed = tickets.remove(ticket);
        return removed != null && !removed.isExpired(clock.getAsLong()) && removed.userName.equals(userName);
    }

    /**
     * Seconds the caller must wait before another code may be requested for an
     * account; 0 when no cooldown applies. This is what stops a local script
     * loop from turning the endpoint into a mail flood.
     */
    public long secondsUntilReissueAllowed(String userName) {
        if (StringUtils.isBlank(userName)) {
            return 0;
        }
        long now = clock.getAsLong();
        long newestIssue = tickets.values().stream()
                .filter(ticket -> ticket.userName.equals(userName) && !ticket.isExpired(now))
                .mapToLong(ticket -> ticket.issuedAt)
                .max()
                .orElse(0L);
        if (newestIssue == 0L) {
            return 0;
        }
        return Math.max(0, reissueCooldownSeconds - (now - newestIssue) / 1000);
    }

    private static String toHex(byte[] bytes) {
        StringBuilder hex = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            hex.append(Character.forDigit((b >> 4) & 0xf, 16)).append(Character.forDigit(b & 0xf, 16));
        }
        return hex.toString();
    }

    private static final class Ticket {
        private final String userName;
        private final String otpSha256;
        private final long expiresAt;
        private final long issuedAt;
        private final AtomicInteger otpFailures = new AtomicInteger();

        private Ticket(String userName, String otpSha256, long expiresAt, long issuedAt) {
            this.userName = userName;
            this.otpSha256 = otpSha256;
            this.expiresAt = expiresAt;
            this.issuedAt = issuedAt;
        }

        private boolean isExpired(long now) {
            return now >= expiresAt;
        }
    }
}
