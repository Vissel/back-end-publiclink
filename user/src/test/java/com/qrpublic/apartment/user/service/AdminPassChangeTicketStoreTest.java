package com.qrpublic.apartment.user.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Ticket lifetime, single use and the attempt ceiling.
 *
 * The clock is injected rather than slept on, so the expiry rules that protect
 * a
 * 60-second window are actually exercised.
 */
class AdminPassChangeTicketStoreTest {

    private static final String USER = "admin";
    private static final String OTHER_USER = "admin2";
    private static final String OTP = "287082";
    private static final String TICKET = "ticket-1";

    /** SHA-256 of "123456", the published vector for a hex-digest check. */
    private static final String SHA256_123456 = "8d969eef6ecad3c29a3a629280e686cf0c3f5d5a86aff3ca12020c923adc6c92";

    private AdminPassChangeTicketStore store;
    private long now;

    @BeforeEach
    void setUp() {
        store = new AdminPassChangeTicketStore();
        ReflectionTestUtils.setField(store, "ttlSeconds", 60);
        ReflectionTestUtils.setField(store, "reissueCooldownSeconds", 10);
        now = 1_700_000_000_000L;
        store.setClock(() -> now);
    }

    private void issue(String ticket, String user, String otp) {
        store.put(ticket, user, AdminPassChangeTicketStore.hashOtp(otp));
    }

    /** Live view of the backing map, for the assertions that need its shape. */
    @SuppressWarnings("unchecked")
    private Map<String, ?> tickets() {
        return (Map<String, ?>) ReflectionTestUtils.getField(store, "tickets");
    }

    @Test
    void storesADigestRatherThanTheCodeItself() {
        issue(TICKET, USER, OTP);

        Object ticket = tickets().values().iterator().next();
        String stored = (String) ReflectionTestUtils.getField(ticket, "otpSha256");

        assertThat(stored).hasSize(64).doesNotContain(OTP);
    }

    @Test
    void hashOtpMatchesTheKnownSha256Vector() {
        assertThat(AdminPassChangeTicketStore.hashOtp("123456")).isEqualTo(SHA256_123456);
    }

    @Test
    void hashOtpRejectsABlankCodeInsteadOfHashingNothing() {
        assertThatThrownBy(() -> AdminPassChangeTicketStore.hashOtp(" ")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void liveTicketMatchesOnlyItsOwnCode() {
        issue(TICKET, USER, OTP);

        assertThat(store.hasLiveTicket(TICKET, USER)).isTrue();
        assertThat(store.matchesOtp(TICKET, USER, OTP)).isTrue();
        assertThat(store.matchesOtp(TICKET, USER, "000000")).isFalse();
    }

    @Test
    void ticketIsBoundToTheAccountThatRequestedIt() {
        issue(TICKET, USER, OTP);

        assertThat(store.hasLiveTicket(TICKET, OTHER_USER)).isFalse();
        assertThat(store.matchesOtp(TICKET, OTHER_USER, OTP)).isFalse();
        assertThat(store.consume(TICKET, OTHER_USER)).isFalse();
    }

    @Test
    void unknownTicketNeverReportsAWrongCode() {
        issue(TICKET, USER, OTP);

        assertThat(store.hasLiveTicket("nope", USER)).isFalse();
        assertThat(store.hasLiveTicket(null, USER)).isFalse();
    }

    @Test
    void ticketDiesAtTheSixtySecondBoundary() {
        issue(TICKET, USER, OTP);

        now += 59_000;
        assertThat(store.hasLiveTicket(TICKET, USER)).isTrue();

        now += 1_001;
        assertThat(store.hasLiveTicket(TICKET, USER)).isFalse();
        assertThat(store.matchesOtp(TICKET, USER, OTP)).isFalse();
        assertThat(store.consume(TICKET, USER)).isFalse();
    }

    @Test
    void consumeIsSingleUse() {
        issue(TICKET, USER, OTP);

        assertThat(store.consume(TICKET, USER)).isTrue();
        assertThat(store.consume(TICKET, USER)).isFalse();
        assertThat(store.matchesOtp(TICKET, USER, OTP)).isFalse();
    }

    @Test
    void twoWrongCodesLeaveTheTicketUsableAndTheThirdKillsIt() {
        issue(TICKET, USER, OTP);

        store.recordOtpFailure(TICKET);
        store.recordOtpFailure(TICKET);
        assertThat(store.hasLiveTicket(TICKET, USER)).isTrue();
        assertThat(store.consume(TICKET, USER)).isTrue();

        issue(TICKET, USER, OTP);
        store.recordOtpFailure(TICKET);
        store.recordOtpFailure(TICKET);
        store.recordOtpFailure(TICKET);
        assertThat(store.hasLiveTicket(TICKET, USER)).isFalse();
    }

    @Test
    void failureOnAnUnknownTicketIsHarmless() {
        store.recordOtpFailure("nope");

        assertThat(tickets()).isEmpty();
    }

    @Test
    void reissuingReplacesThePreviousCodeForThatAccount() {
        issue("ticket-a", USER, "111111");

        issue("ticket-b", USER, "222222");

        assertThat(store.hasLiveTicket("ticket-a", USER)).isFalse();
        assertThat(store.matchesOtp("ticket-b", USER, "222222")).isTrue();
        assertThat(tickets()).hasSize(1);
    }

    @Test
    void anotherAccountKeepsItsOwnTicket() {
        issue(TICKET, USER, OTP);

        issue("ticket-2", OTHER_USER, "654321");

        assertThat(store.hasLiveTicket(TICKET, USER)).isTrue();
        assertThat(store.hasLiveTicket("ticket-2", OTHER_USER)).isTrue();
    }

    @Test
    void cooldownBlocksAnImmediateReissueAndThenExpires() {
        issue(TICKET, USER, OTP);

        assertThat(store.secondsUntilReissueAllowed(USER)).isEqualTo(10);

        now += 4_000;
        assertThat(store.secondsUntilReissueAllowed(USER)).isEqualTo(6);

        now += 6_000;
        assertThat(store.secondsUntilReissueAllowed(USER)).isZero();
    }

    @Test
    void cooldownIgnoresOtherAccountsAndExpiredTickets() {
        issue(TICKET, USER, OTP);

        assertThat(store.secondsUntilReissueAllowed(OTHER_USER)).isZero();
        assertThat(store.secondsUntilReissueAllowed(null)).isZero();

        now += 61_000;
        assertThat(store.secondsUntilReissueAllowed(USER)).isZero();
    }

    @Test
    void issuePurgesEntriesThatAlreadyExpired() {
        issue("stale", OTHER_USER, "111111");
        now += 61_000;

        issue(TICKET, USER, OTP);

        assertThat(tickets()).containsKey(TICKET);
        assertThat(store.hasLiveTicket("stale", OTHER_USER)).isFalse();
    }

    @Test
    void ttlIsPublishedForTheResponseAndTheMailBody() {
        assertThat(store.getTtlSeconds()).isEqualTo(60);
    }
}
