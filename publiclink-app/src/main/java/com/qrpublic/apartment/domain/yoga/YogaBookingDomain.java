package com.qrpublic.apartment.domain.yoga;

import com.qrpublic.apartment.core.model.SellerPlanModel;
import com.qrpublic.apartment.core.model.YogaBookingModel;
import com.qrpublic.apartment.core.model.YogaClassModel;
import com.qrpublic.apartment.core.model.YogaEnvModel;
import com.qrpublic.apartment.core.model.YogaOccurrenceModel;
import com.qrpublic.apartment.core.service.CoreNotificationService;
import com.qrpublic.apartment.core.service.CoreSellerPaymentPlanService;
import com.qrpublic.apartment.core.service.CoreYogaBookingService;
import com.qrpublic.apartment.core.service.CoreYogaClassService;
import com.qrpublic.apartment.exception.ApplicationException;
import com.qrpublic.apartment.service.AccountPasswordStatusService;
import com.qrpublic.apartment.service.CallerRoleService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Booking business rules: calendar assembly, slot reservation with the
 * buyer-identity decision tree, cancellation with plan-day refund, and the
 * date-range occurrence list shown below the calendar.
 */
@Slf4j
@Component
public class YogaBookingDomain {

    public static final String MODE_PLAN = CoreYogaBookingService.MODE_PLAN;
    public static final String MODE_PAYG = CoreYogaBookingService.MODE_PAY_AS_YOU_GO;

    @Autowired
    private YogaEnvAccess yogaEnvAccess;

    @Autowired
    private CoreYogaClassService coreYogaClassService;

    @Autowired
    private CoreYogaBookingService coreYogaBookingService;

    @Autowired
    private CoreSellerPaymentPlanService coreSellerPaymentPlanService;

    @Autowired
    private CoreNotificationService coreNotificationService;

    @Autowired
    private AccountPasswordStatusService accountPasswordStatusService;

    @Autowired
    private CallerRoleService callerRoleService;

    /**
     * Weekly grid for the calendar screen. weekStart must be a Monday.
     * callerUsername is the gateway-forwarded identity (may be blank); the
     * seller-vs-buyer view is derived from env ownership here, and an admin
     * caller counts as the seller of any page.
     */
    @Transactional(readOnly = true)
    public List<YogaOccurrenceModel> calendar(String token, LocalDate weekStart, String callerUsername) {
        YogaEnvModel env = yogaEnvAccess.resolveForRead(token);
        boolean callerIsSeller = callerRoleService.isOwnerOrAdmin(callerUsername, env.getSellerUsername());
        return assembleOccurrences(env, weekStart, weekStart.plusDays(6), callerUsername, callerIsSeller);
    }

    /**
     * Below-calendar class list for a date range, classes with 0 remaining
     * included (requirement: show sold-out occurrences too).
     */
    @Transactional(readOnly = true)
    public List<YogaOccurrenceModel> listOccurrences(String token, LocalDate from, LocalDate to,
            String callerUsername) {
        if (from == null || to == null || from.isAfter(to)) {
            throw new ApplicationException("A valid date-from/date-to range is required.", 400);
        }
        if (from.plusDays(92).isBefore(to)) {
            throw new ApplicationException("The range may not exceed 92 days.", 400);
        }
        YogaEnvModel env = yogaEnvAccess.resolveForRead(token);
        boolean callerIsSeller = callerRoleService.isOwnerOrAdmin(callerUsername, env.getSellerUsername());
        return assembleOccurrences(env, from, to, callerUsername, callerIsSeller);
    }

    private List<YogaOccurrenceModel> assembleOccurrences(YogaEnvModel env, LocalDate from, LocalDate to,
            String callerUsername, boolean callerIsSeller) {
        List<YogaClassModel> classes = coreYogaClassService.findActiveByEnv(env.getEnvId());
        if (classes.isEmpty()) {
            return List.of();
        }

        // A class is a weekly recurring template, but its occurrences only exist
        // while this environment is on sale. Without this clamp the calendar
        // keeps projecting the template into weeks after the sale window ended
        // and reports those copies as bookable - the same class then looks past
        // in the current week and active in the next one. Sellers still see the
        // days before the window opens so they can lay the schedule out early;
        // buyers only ever get dates of the paid window.
        LocalDate effectiveFrom = from;
        LocalDate effectiveTo = to;
        if (!callerIsSeller && env.getWillStartedAtMillis() != null) {
            LocalDate saleStart = yogaEnvAccess.dbDateOf(env.getWillStartedAtMillis());
            if (effectiveFrom.isBefore(saleStart)) {
                effectiveFrom = saleStart;
            }
        }
        if (env.getWillEndedAtMillis() != null) {
            LocalDate saleEnd = yogaEnvAccess.dbDateOf(env.getWillEndedAtMillis());
            if (effectiveTo.isAfter(saleEnd)) {
                effectiveTo = saleEnd;
            }
        }
        if (effectiveFrom.isAfter(effectiveTo)) {
            return List.of();
        }

        Map<String, Integer> bookedCounts = coreYogaBookingService.countBookedByEnvRange(env.getEnvId(), effectiveFrom,
                effectiveTo);
        Map<String, YogaBookingModel> myBookings = callerIsSeller || callerUsername == null
                ? Map.of()
                : coreYogaBookingService.findOpenByBuyerInRange(env.getEnvId(), callerUsername, effectiveFrom,
                        effectiveTo);

        LocalDate today = yogaEnvAccess.scheduleToday();
        LocalTime nowTime = yogaEnvAccess.scheduleNowTime();

        List<YogaOccurrenceModel> occurrences = new ArrayList<>();
        for (YogaClassModel yogaClass : classes) {
            for (LocalDate date = effectiveFrom; !date.isAfter(effectiveTo); date = date.plusDays(1)) {
                if (date.getDayOfWeek().getValue() != yogaClass.getDayOfWeek()) {
                    continue;
                }
                String key = yogaClass.getClassCode() + "|" + date;
                int booked = bookedCounts.getOrDefault(key, 0);
                int remaining = Math.max(0, yogaClass.getCapacity() - booked);
                // Schedule semantics pinned to Asia/Ho_Chi_Minh: an occurrence
                // is past the moment its start time has passed, not its end.
                // A class that started earlier today is no longer bookable.
                boolean past = date.isBefore(today)
                        || (date.isEqual(today) && !LocalTime.parse(yogaClass.getStartTime()).isAfter(nowTime));
                java.time.Instant startInstant = yogaEnvAccess.occurrenceStart(date, yogaClass.getStartTime());
                // Emit a plain ISO-8601 instant. A zoned form such as
                // "2026-12-04T06:00+07:00[Asia/Ho_Chi_Minh]" is NOT parseable by
                // JavaScript's Date, which silently turned every comparison into
                // NaN and kept already-finished classes looking bookable.
                String startsAt = startInstant == null ? null : startInstant.toString();
                YogaBookingModel mine = myBookings.get(key);
                occurrences.add(YogaOccurrenceModel.builder()
                        .classCode(yogaClass.getClassCode())
                        .date(date.toString())
                        .dayOfWeek(yogaClass.getDayOfWeek())
                        .startTime(yogaClass.getStartTime())
                        .endTime(yogaClass.getEndTime())
                        .title(yogaClass.getTitle())
                        .coach(yogaClass.getCoach())
                        .capacity(yogaClass.getCapacity())
                        .booked(booked)
                        .remaining(remaining)
                        .past(past)
                        .startsAt(startsAt)
                        .myBookingCode(mine != null ? mine.getBookingCode() : null)
                        .myPaymentMode(mine != null ? mine.getPaymentMode() : null)
                        .build());
            }
        }
        return occurrences;
    }

    /**
     * Reserve one slot. The identity decision tree:
     * - seller caller: books on behalf of a plan buyer (PLAN, no buyer
     * password needed) or a walk-in name (PAY_AS_YOU_GO);
     * - buyer caller with an ACTIVE plan in this env: PLAN, requires the
     * password-set account; DAYS checks the class date against the package's
     * validity window, BOOKINGS consumes one unit;
     * - anyone else: PAY_AS_YOU_GO with a required buyer name.
     */
    @Transactional
    public YogaBookingModel book(String token, String classCode, LocalDate date, String buyerName,
            String planBuyerUsername, String requestedMode, String callerUsername, boolean callerIsSeller) {
        YogaEnvModel env = yogaEnvAccess.resolveForBooking(token);
        if (date == null) {
            throw new ApplicationException("A booking date is required.", 400);
        }
        if (date.isBefore(yogaEnvAccess.scheduleToday())) {
            throw new ApplicationException("Cannot book a class in the past.", 400);
        }
        // Reject bookings whose occurrence has already started, evaluated in
        // the yoga schedule zone. The frontend's stale tab or a direct API
        // call must never sell a seat in a class already under way.
        YogaClassModel yogaClass = coreYogaClassService.findByCode(classCode);
        if (!env.getEnvId().equals(yogaClass.getEnvId())) {
            throw new ApplicationException("Class does not belong to this page.", 403);
        }
        if (yogaEnvAccess.hasStarted(date, yogaClass.getStartTime())) {
            throw new ApplicationException("Cannot book a class that has already started.", 400);
        }
        // The calendar already hides dates outside the paid window; booking one
        // anyway (stale tab, direct API call) would sell a class the plan no
        // longer covers.
        if (env.getWillEndedAtMillis() != null
                && date.isAfter(yogaEnvAccess.dbDateOf(env.getWillEndedAtMillis()))) {
            throw new ApplicationException("This class is outside the sale window.", 400);
        }

        String mode = requestedMode == null || requestedMode.isBlank() ? null : requestedMode.toUpperCase();
        String buyerUsername = null;
        String resolvedName = buyerName;
        Long sellerPlanId = null;

        if (callerIsSeller) {
            if (planBuyerUsername != null && !planBuyerUsername.isBlank()) {
                SellerPlanModel plan = requireActivePlan(env.getEnvId(), planBuyerUsername, date);
                resolvedName = plan.getBuyerName();
                buyerUsername = plan.getBuyerUsername();
                mode = MODE_PLAN;
            } else {
                assertName(buyerName);
                mode = MODE_PAYG;
            }
        } else {
            boolean anonymous = callerUsername == null || callerUsername.isBlank();
            SellerPlanModel plan = anonymous
                    ? null
                    : coreSellerPaymentPlanService.findPlanForDate(env.getEnvId(), callerUsername, date);
            if (anonymous && MODE_PLAN.equals(mode)) {
                throw new ApplicationException("Sign in to book with your package.", 401);
            }
            // Package payment takes precedence over a stale PAYG selection. An
            // unusable package must fail validation, never create another charge.
            boolean ownsPackage = !anonymous && plan == null
                    && !coreSellerPaymentPlanService
                            .findPlansByEnvAndBuyer(env.getEnvId(), callerUsername).isEmpty();
            if (plan != null || ownsPackage || MODE_PLAN.equals(mode)) {
                if (plan == null) {
                    plan = requireActivePlan(env.getEnvId(), callerUsername, date);
                }
                // plan buyer booking themselves: password must be completed
                if (!accountPasswordStatusService.isPasswordSet(callerUsername)) {
                    throw new ApplicationException(
                            "Please set your password with the link the seller sent before booking with your plan.",
                            403);
                }
                buyerUsername = callerUsername;
                resolvedName = plan.getBuyerName();
                mode = MODE_PLAN;
            } else {
                // Only visitors without a package use pay-as-you-go.
                // Always bind the authenticated caller as the booking owner,
                // regardless of whether a display name was supplied. Only a
                // truly anonymous visitor (no caller username) falls back to
                // the walk-in name. Historical bug: supplying a name dropped
                // the username, so the buyer's own history never saw it.
                if (callerUsername != null && !callerUsername.isBlank()) {
                    buyerUsername = callerUsername;
                    if (resolvedName == null || resolvedName.isBlank()) {
                        resolvedName = callerUsername;
                    }
                } else {
                    assertName(buyerName);
                }
                mode = MODE_PAYG;
            }
        }

        if (MODE_PLAN.equals(mode)) {
            // DAYS packages validate the requested class date against their
            // fixed window and do not charge per booking. BOOKINGS packages
            // still track whether this is a distinct date for information.
            boolean newDay = coreYogaBookingService.countPlanBookingsOnDate(buyerUsername, date) == 0;
            sellerPlanId = coreSellerPaymentPlanService.consumeQuota(
                    requireActivePlan(env.getEnvId(), buyerUsername, date).getSellerPlanCode(), newDay, date);
        }

        YogaBookingModel booking = coreYogaBookingService.book(classCode, date, buyerUsername,
                resolvedName == null ? null : resolvedName.trim(), sellerPlanId, mode,
                callerIsSeller ? env.getSellerUsername() : buyerUsername, null);

        notifySeller(env, booking);
        return booking;
    }

    @Transactional
    public YogaBookingModel cancel(String token, String bookingCode, String callerUsername,
            boolean callerIsSeller) {
        YogaEnvModel env = yogaEnvAccess.resolveForBooking(token);
        YogaBookingModel booking = coreYogaBookingService.findByCode(bookingCode);

        boolean ownBooking = callerUsername != null && callerUsername.equals(booking.getBuyerUsername());
        if (!callerIsSeller && !ownBooking) {
            throw new ApplicationException("This booking belongs to another buyer.", 403);
        }
        // Bind the booking to the environment before mutating: a caller who
        // guesses a bookingCode from another page must not cancel it.
        YogaClassModel yogaClass = coreYogaClassService.findByCode(booking.getClassCode());
        if (!env.getEnvId().equals(yogaClass.getEnvId())) {
            throw new ApplicationException("Booking does not belong to this page.", 403);
        }
        LocalDate date = LocalDate.parse(booking.getDate());
        if (date.isBefore(yogaEnvAccess.scheduleToday())) {
            throw new ApplicationException("Cannot cancel a class that already happened.", 400);
        }

        YogaBookingModel cancelled = coreYogaBookingService.cancel(bookingCode, callerUsername);
        if (MODE_PLAN.equals(cancelled.getPaymentMode())) {
            // Only BOOKINGS packages have a refundable distinct-date counter.
            // A DAYS package's elapsed calendar time is never restored.
            boolean lastOfDay = coreYogaBookingService
                    .countPlanBookingsOnDate(cancelled.getBuyerUsername(), date) == 0;
            coreSellerPaymentPlanService.refundQuota(cancelled.getSellerPlanId(), lastOfDay);
        }
        return cancelled;
    }

    @Transactional(readOnly = true)
    public List<YogaBookingModel> sellerBookings(String token, String sellerUsername,
            LocalDate from, LocalDate to) {
        YogaEnvModel env = yogaEnvAccess.resolveForSeller(token, sellerUsername);
        if (from == null || to == null) {
            LocalDate today = yogaEnvAccess.scheduleToday();
            from = today.minusDays(31);
            to = today.plusDays(31);
        }
        return coreYogaBookingService.findByEnvAndRange(env.getEnvId(), from, to);
    }

    /**
     * Registered buyers of one occurrence, seller view only: the caller must
     * own the page and the class must live on it, so one seller can never read
     * another seller's buyer list.
     */
    @Transactional(readOnly = true)
    public List<YogaBookingModel> attendees(String token, String classCode, LocalDate date, String callerUsername) {
        if (date == null) {
            throw new ApplicationException("A booking date is required.", 400);
        }
        YogaEnvModel env = yogaEnvAccess.resolveForSeller(token, callerUsername);
        YogaClassModel yogaClass = coreYogaClassService.findByCode(classCode);
        if (!env.getEnvId().equals(yogaClass.getEnvId())) {
            throw new ApplicationException("Class does not belong to this page.", 403);
        }
        return coreYogaBookingService.findAttendeesBySlot(classCode, date);
    }

    @Transactional
    public YogaBookingModel toggleBooking(String token, String sellerUsername, String bookingCode,
            boolean paid, boolean attended) {
        YogaEnvModel env = yogaEnvAccess.resolveForSeller(token, sellerUsername);
        YogaBookingModel booking = coreYogaBookingService.findByCode(bookingCode);
        // ownership is class -> env; verify through the class model
        YogaClassModel yogaClass = coreYogaClassService.findByCode(booking.getClassCode());
        if (!env.getEnvId().equals(yogaClass.getEnvId())) {
            throw new ApplicationException("Booking does not belong to this page.", 403);
        }
        return coreYogaBookingService.toggle(bookingCode, paid, attended);
    }

    /**
     * Seller's second dialog step: did the buyer pay? Attendance is left
     * untouched, and the page-ownership rule is the same as the toggle above.
     */
    @Transactional
    public YogaBookingModel setPaid(String token, String sellerUsername, String bookingCode, boolean paid) {
        YogaEnvModel env = yogaEnvAccess.resolveForSeller(token, sellerUsername);
        YogaBookingModel booking = coreYogaBookingService.findByCode(bookingCode);
        YogaClassModel yogaClass = coreYogaClassService.findByCode(booking.getClassCode());
        if (!env.getEnvId().equals(yogaClass.getEnvId())) {
            throw new ApplicationException("Booking does not belong to this page.", 403);
        }
        return coreYogaBookingService.setPaid(bookingCode, paid, sellerUsername);
    }

    /**
     * Buyer self-report of a transfer payment. The link only has to be
     * signature-valid (an expired sale window must not strand a booking that
     * was already saved), but the booking must still belong to this page:
     * a code guessed from another product is refused after the ownership
     * check inside the core layer.
     */
    @Transactional
    public YogaBookingModel confirmPayment(String token, String bookingCode, String confirmToken,
            String callerUsername) {
        if (bookingCode == null || bookingCode.isBlank()) {
            throw new ApplicationException("Booking code is required.", 400);
        }
        YogaEnvModel env = yogaEnvAccess.resolveForRead(token);
        YogaBookingModel booking = coreYogaBookingService.findByCode(bookingCode);
        YogaClassModel yogaClass = coreYogaClassService.findByCode(booking.getClassCode());
        if (!env.getEnvId().equals(yogaClass.getEnvId())) {
            throw new ApplicationException("Booking does not belong to this page.", 403);
        }
        return coreYogaBookingService.confirmPaid(bookingCode, callerUsername, confirmToken);
    }

    /** Single-use guest capability; only issued for an open, unpaid booking. */
    @Transactional
    public String issueConfirmCapability(String bookingCode) {
        return coreYogaBookingService.issueConfirmCapability(bookingCode);
    }

    /** Buyer-facing: open bookings of the caller inside this environment. */
    @Transactional(readOnly = true)
    public List<YogaBookingModel> myBookings(String token, String callerUsername) {
        YogaEnvModel env = yogaEnvAccess.resolveForRead(token);
        if (callerUsername == null || callerUsername.isBlank()) {
            return List.of();
        }
        LocalDate today = yogaEnvAccess.scheduleToday();
        return coreYogaBookingService.findByEnvAndRange(env.getEnvId(), today.minusDays(7), today.plusDays(92))
                .stream()
                .filter(b -> callerUsername.equals(b.getBuyerUsername()))
                .toList();
    }

    /**
     * The plan that pays for a class on {@code date}. A buyer may hold several
     * plans on one page, so the lookup is date-aware: only a window that covers
     * the class can be used, and a buyer whose plans all miss that date is told
     * so instead of being told they have no plan at all.
     */
    private SellerPlanModel requireActivePlan(String envId, String buyerUsername, LocalDate date) {
        SellerPlanModel plan = coreSellerPaymentPlanService.findPlanForDate(envId, buyerUsername, date);
        if (plan == null) {
            boolean ownsAnyPlan = !coreSellerPaymentPlanService
                    .findPlansByEnvAndBuyer(envId, buyerUsername).isEmpty();
            if (ownsAnyPlan) {
                throw new ApplicationException(
                        "None of this buyer's plans covers this class date.", 403);
            }
            throw new ApplicationException("This buyer has no payment plan on this page.", 404);
        }
        if (!"ACTIVE".equals(plan.getState())) {
            throw new ApplicationException("This buyer's payment plan is not active.", 403);
        }
        if (plan.getRemainingDays() <= 0) {
            String unit = plan.countsBookings() ? "bookings" : "days";
            int used = plan.countsBookings() ? plan.getUsedBookings() : plan.getUsedDays();
            throw new ApplicationException("The buyer's plan has no " + unit + " left ("
                    + used + "/" + plan.getTotalDays() + "). Ask the seller to top it up.", 403);
        }
        return plan;
    }

    private void assertName(String buyerName) {
        if (buyerName == null || buyerName.isBlank()) {
            throw new ApplicationException("Buyer name is required for a pay-as-you-go booking.", 400);
        }
    }

    private void notifySeller(YogaEnvModel env, YogaBookingModel booking) {
        try {
            coreNotificationService.notifyUsernames(
                    List.of(env.getSellerUsername()),
                    "New yoga booking",
                    booking.getTitle() + " on " + booking.getDate() + " " + booking.getStartTime()
                            + " — "
                            + (booking.getBuyerName() != null ? booking.getBuyerName() : booking.getBuyerUsername())
                            + " (" + booking.getPaymentMode() + ")",
                    "YOGA_BOOKING",
                    booking.getBuyerUsername() != null ? booking.getBuyerUsername() : env.getSellerUsername());
        } catch (Exception e) {
            log.warn("Seller notification failed for booking [{}]: {}", booking.getBookingCode(), e.getMessage());
        }
    }
}
