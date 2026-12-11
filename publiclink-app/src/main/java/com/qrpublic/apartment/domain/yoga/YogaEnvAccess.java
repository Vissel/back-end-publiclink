package com.qrpublic.apartment.domain.yoga;

import com.qrpublic.apartment.constant.LinkConstant;
import com.qrpublic.apartment.core.model.YogaEnvModel;
import com.qrpublic.apartment.core.service.CoreTimezoneService;
import com.qrpublic.apartment.core.service.CoreYogaEnvironmentService;
import com.qrpublic.apartment.exception.ApplicationException;
import com.qrpublic.apartment.service.CallerRoleService;
import com.qrpublic.apartment.service.LinkService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Date;

/**
 * Shared token -> environment resolution and lifetime enforcement for the
 * yoga feature. Reading the calendar tolerates an expired link (sellers
 * legitimately review past environments, same rule as the plain sale space);
 * booking asserts the link is valid AND the environment still alive, matching
 * OrderImpl's enforcement (state + precise willEndedAt).
 *
 * <p>
 * Schedule semantics (which occurrence is still bookable, which one has
 * started) are pinned to Asia/Ho_Chi_Minh regardless of the browser, the
 * application server's default zone or the database session zone. The rest
 * of the app keeps its existing UTC/DB-zone storage untouched; only yoga
 * occurrence boundaries use this zone.
 */
@Slf4j
@Component
public class YogaEnvAccess {

    /** Yoga schedule zone: class times are Vietnamese wall-clock times. */
    public static final ZoneId SCHEDULE_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    @Autowired
    private LinkService linkService;

    @Autowired
    private CoreYogaEnvironmentService coreYogaEnvironmentService;

    @Autowired
    private CoreTimezoneService coreTimezoneService;

    @Autowired
    private CallerRoleService callerRoleService;

    /** Read access: signature-valid token only, expiry tolerated on purpose. */
    public YogaEnvModel resolveForRead(String token) {
        if (token == null || token.isBlank() || !linkService.validateLinkButNotExpiredValidation(token)) {
            throw new ApplicationException("Invalid link.", 401);
        }
        // Expiry-tolerant extraction: the guard above deliberately accepts an
        // expired link, so reading the subject must not strict-parse and throw
        // ExpiredJwtException (which escaped as a 500 on plan/list).
        String requestUuid = (String) linkService.extractClaimByKeyAllowExpired(token, LinkConstant.CLAIM_SUBJECT);
        YogaEnvModel env = coreYogaEnvironmentService.resolveByRequestUuid(requestUuid);
        if (!CoreYogaEnvironmentService.TYPE_YOGA.equals(env.getProductType())) {
            throw new ApplicationException("This link is not a yoga booking page.", 400);
        }
        return env;
    }

    /**
     * Write access (booking): live link + active environment + not past deadline.
     */
    public YogaEnvModel resolveForBooking(String token) {
        if (token == null || token.isBlank() || !linkService.validateLink(token)) {
            throw new ApplicationException("Invalid or expired link.", 401);
        }
        YogaEnvModel env = resolveForRead(token);
        assertAlive(env);
        return env;
    }

    /**
     * Seller management access: the owner, or an admin acting for them.
     */
    public YogaEnvModel resolveForSeller(String token, String sellerUsername) {
        YogaEnvModel env = resolveForRead(token);
        if (!callerRoleService.isOwnerOrAdmin(sellerUsername, env.getSellerUsername())) {
            throw new ApplicationException("This yoga page belongs to another seller.", 403);
        }
        return env;
    }

    public void assertAlive(YogaEnvModel env) {
        if (!env.isActive()) {
            throw new ApplicationException("This product link is no longer active.", 410);
        }
        // Same window rule as OrderImpl: a sale that has not opened yet takes no
        // bookings, and one the seller closed early stops at willEndedAt rather
        // than waiting for the hourly job to flip state.
        if (env.getWillStartedAtMillis() != null && env.getWillStartedAtMillis() > System.currentTimeMillis()) {
            throw new ApplicationException("This product link has not started yet.", 410);
        }
        if (env.getWillEndedAtMillis() != null && env.getWillEndedAtMillis() < System.currentTimeMillis()) {
            throw new ApplicationException("This product link has ended.", 410);
        }
    }

    /**
     * Today's calendar date in the yoga schedule zone. Do NOT use for
     * plan-window comparisons, which keep the DB zone; only for whether a
     * class occurrence has already begun.
     */
    public LocalDate scheduleToday() {
        return Instant.now().atZone(SCHEDULE_ZONE).toLocalDate();
    }

    /** Current wall-clock time in the yoga schedule zone. */
    public LocalTime scheduleNowTime() {
        return Instant.now().atZone(SCHEDULE_ZONE).toLocalTime();
    }

    /** The absolute instant used to age occurrences, exposed to the frontend. */
    public ZonedDateTime scheduleNow() {
        return Instant.now().atZone(SCHEDULE_ZONE);
    }

    /**
     * The instant at which the given date + HH:mm wall-clock class start
     * becomes past, resolved in the schedule zone. Returns null when either
     * part is missing so callers can decide their own default.
     */
    public Instant occurrenceStart(LocalDate date, String startTime) {
        if (date == null || startTime == null || startTime.isBlank()) {
            return null;
        }
        try {
            LocalDateTime ldt = LocalDateTime.of(date, LocalTime.parse(startTime));
            return ldt.atZone(SCHEDULE_ZONE).toInstant();
        } catch (Exception e) {
            log.warn("Unparseable yoga occurrence start date={} time={}", date, startTime);
            return null;
        }
    }

    /**
     * True when the occurrence has started, evaluated in the schedule zone.
     * A missing start instant is treated as not-past so a bad row never
     * silently hides a class from the calendar.
     */
    public boolean hasStarted(LocalDate date, String startTime) {
        Instant start = occurrenceStart(date, startTime);
        if (start == null) {
            return false;
        }
        return !Instant.now().isBefore(start);
    }

    /** A lifetime epoch-millis value as a DB-zone date, for window comparisons. */
    public LocalDate dbDateOf(long epochMillis) {
        return java.time.Instant.ofEpochMilli(epochMillis)
                .atZone(ZoneId.of(coreTimezoneService.getDatabaseTimeZone().getID()))
                .toLocalDate();
    }

    private java.time.ZonedDateTime toDbZone(Date now) {
        return now.toInstant().atZone(ZoneId.of(coreTimezoneService.getDatabaseTimeZone().getID()));
    }

    /**
     * Retained for callers that legitimately need the DB-zone today (plan
     * window checks). New yoga occurrence logic must use {@link #scheduleToday()}
     * instead, so class boundaries never depend on the deployed DB session zone.
     */
    public LocalDate dbToday() {
        return toDbZone(coreTimezoneService.getNow()).toLocalDate();
    }

    public LocalTime dbNowTime() {
        return toDbZone(coreTimezoneService.getNow()).toLocalTime();
    }
}
