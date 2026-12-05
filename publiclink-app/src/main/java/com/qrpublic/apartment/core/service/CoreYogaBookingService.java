package com.qrpublic.apartment.core.service;

import com.qrpublic.apartment.core.model.YogaBookingModel;
import com.qrpublic.apartment.entity.YogaBooking;
import com.qrpublic.apartment.entity.YogaClass;
import com.qrpublic.apartment.exception.ApplicationException;
import com.qrpublic.apartment.exception.ResourceNotFoundException;
import com.qrpublic.apartment.repository.YogaBookingRepository;
import com.qrpublic.apartment.repository.YogaClassRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Core layer for yoga bookings. Slot accounting happens here under a
 * pessimistic write lock on the class row so two concurrent bookings on the
 * same occurrence can never oversell capacity.
 */
@Slf4j
@Service
public class CoreYogaBookingService {

    public static final String STATUS_BOOKED = "BOOKED";
    public static final String STATUS_CANCELLED = "CANCELLED";
    public static final String MODE_PLAN = "PLAN";
    public static final String MODE_PAY_AS_YOU_GO = "PAY_AS_YOU_GO";

    private static final DateTimeFormatter BOOKED_AT_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    /** Guest confirmation capabilities live 24 hours and are single-use. */
    private static final Duration CONFIRM_TTL = Duration.ofHours(24);
    private static final SecureRandom CONFIRM_RANDOM = new SecureRandom();

    @Autowired
    private YogaBookingRepository yogaBookingRepository;

    @Autowired
    private YogaClassRepository yogaClassRepository;

    /**
     * Insert a booking after asserting capacity and duplicate rules. The class
     * row is locked first; the caller (domain) has already validated identity,
     * env lifetime and plan days.
     */
    @Transactional
    public YogaBookingModel book(String classCode, LocalDate date, String buyerUsername, String buyerName,
            Long sellerPlanId, String paymentMode, String bookedBy, String note) {
        YogaClass yogaClass = yogaClassRepository.findByClassCodeForUpdate(classCode)
                .orElseThrow(() -> new ResourceNotFoundException("Yoga class not found: " + classCode));
        if (!yogaClass.isActive()) {
            throw new ApplicationException("This class is no longer scheduled.", 400);
        }
        if (date.getDayOfWeek().getValue() != yogaClass.getDayOfWeek()) {
            throw new ApplicationException("The selected date does not match the class weekday.", 400);
        }

        long booked = yogaBookingRepository.countBookedSlots(yogaClass.getClassId(), date);
        if (booked >= yogaClass.getCapacity()) {
            throw new ApplicationException("No slot left for this class on the selected date.", 409);
        }

        if (buyerUsername != null && !buyerUsername.isBlank()) {
            yogaBookingRepository.findOpenByBuyerAndSlot(yogaClass.getClassId(), date, buyerUsername)
                    .ifPresent(existing -> {
                        throw new ApplicationException("This buyer already holds a slot in this class on this date.",
                                409);
                    });
        }

        YogaBooking entity = new YogaBooking();
        entity.setBookingCode(UUID.randomUUID().toString());
        entity.setYogaClass(yogaClass);
        entity.setBookingDate(date);
        entity.setBuyerUsername(buyerUsername == null || buyerUsername.isBlank() ? null : buyerUsername);
        entity.setBuyerName(buyerName);
        entity.setSellerPlanId(sellerPlanId);
        entity.setPaymentMode(paymentMode);
        entity.setStatus(STATUS_BOOKED);
        entity.setPaid(MODE_PLAN.equals(paymentMode)); // a consumed plan day IS the payment
        entity.setBookedBy(bookedBy);
        entity.setNote(note);
        YogaBooking saved = yogaBookingRepository.save(entity);
        log.info("Booked class [{}] on [{}] mode [{}] buyer [{}]", classCode, date, paymentMode,
                buyerUsername != null ? buyerUsername : buyerName);
        return toModel(saved);
    }

    @Transactional
    public YogaBookingModel cancel(String bookingCode, String cancelledBy) {
        YogaBooking entity = getEntity(bookingCode);
        if (!STATUS_BOOKED.equals(entity.getStatus())) {
            throw new ApplicationException("Booking is already closed.", 400);
        }
        entity.setStatus(STATUS_CANCELLED);
        entity.setUpdatedAt(new Timestamp(System.currentTimeMillis()));
        log.info("Booking [{}] cancelled by [{}]", bookingCode, cancelledBy);
        return toModel(yogaBookingRepository.save(entity));
    }

    @Transactional
    public YogaBookingModel toggle(String bookingCode, boolean paid, boolean attended) {
        YogaBooking entity = getEntity(bookingCode);
        entity.setPaid(paid);
        entity.setAttended(attended);
        if (!paid) {
            // A seller correction to unpaid revokes any guest capability still
            // pending for this booking, so it cannot replay a later confirmation.
            clearConfirmCapability(entity);
        }
        entity.setUpdatedAt(new Timestamp(System.currentTimeMillis()));
        return toModel(yogaBookingRepository.save(entity));
    }

    /**
     * Seller correction of the payment state only. Attendance is preserved:
     * the seller's second dialog step answers "did this buyer pay?" and must
     * not reset who actually showed up.
     */
    @Transactional
    public YogaBookingModel setPaid(String bookingCode, boolean paid, String confirmedBy) {
        YogaBooking entity = getEntityForUpdate(bookingCode);
        if (!STATUS_BOOKED.equals(entity.getStatus())) {
            throw new ApplicationException("Booking is already closed.", 400);
        }
        entity.setPaid(paid);
        entity.setPaidConfirmedAt(new Timestamp(System.currentTimeMillis()));
        entity.setPaidConfirmedBy(confirmedBy);
        if (!paid) {
            clearConfirmCapability(entity);
        }
        entity.setUpdatedAt(new Timestamp(System.currentTimeMillis()));
        return toModel(yogaBookingRepository.save(entity));
    }

    /**
     * Issue the single-use capability an anonymous buyer redeems after making
     * the transfer. Only the SHA-256 hash is stored; the raw value is returned
     * to the caller exactly once. Null when the booking cannot take one
     * (already paid or closed).
     */
    @Transactional
    public String issueConfirmCapability(String bookingCode) {
        YogaBooking entity = getEntityForUpdate(bookingCode);
        if (entity.isPaid() || !STATUS_BOOKED.equals(entity.getStatus())) {
            return null;
        }
        byte[] bytes = new byte[32];
        CONFIRM_RANDOM.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        entity.setPaymentConfirmHash(sha256Hex(raw));
        entity.setPaymentConfirmExpiresAt(new Timestamp(System.currentTimeMillis() + CONFIRM_TTL.toMillis()));
        entity.setPaymentConfirmConsumedAt(null);
        yogaBookingRepository.save(entity);
        return raw;
    }

    /**
     * Flip a PAYG booking to paid. An authenticated caller must own the
     * booking; an anonymous caller must present the unexpired, unconsumed
     * capability issued at creation. Already-paid bookings are returned as-is
     * so a retry is idempotent, and a consumed capability cannot replay a
     * later seller correction back to paid.
     */
    @Transactional
    public YogaBookingModel confirmPaid(String bookingCode, String callerUsername, String rawToken) {
        YogaBooking entity = getEntityForUpdate(bookingCode);
        if (!STATUS_BOOKED.equals(entity.getStatus())) {
            throw new ApplicationException("This booking is no longer open.", 400);
        }
        if (entity.isPaid()) {
            return toModel(entity);
        }
        boolean authenticated = callerUsername != null && !callerUsername.isBlank();
        if (authenticated) {
            if (!callerUsername.equals(entity.getBuyerUsername())) {
                throw new ApplicationException("This booking belongs to another buyer.", 403);
            }
        } else {
            if (rawToken == null || rawToken.isBlank()) {
                throw new ApplicationException("A booking confirmation token is required.", 401);
            }
            String hash = entity.getPaymentConfirmHash();
            if (hash == null || !hash.equals(sha256Hex(rawToken))) {
                throw new ApplicationException("This confirmation is not valid for the booking.", 403);
            }
            if (entity.getPaymentConfirmConsumedAt() != null) {
                throw new ApplicationException("This confirmation has already been used.", 409);
            }
            if (entity.getPaymentConfirmExpiresAt() != null
                    && entity.getPaymentConfirmExpiresAt().getTime() < System.currentTimeMillis()) {
                throw new ApplicationException("This confirmation has expired. Ask the seller to confirm.", 410);
            }
            entity.setPaymentConfirmConsumedAt(new Timestamp(System.currentTimeMillis()));
        }
        entity.setPaid(true);
        entity.setPaidConfirmedAt(new Timestamp(System.currentTimeMillis()));
        entity.setPaidConfirmedBy(authenticated ? callerUsername : "guest");
        entity.setUpdatedAt(new Timestamp(System.currentTimeMillis()));
        log.info("Booking [{}] marked paid by [{}]", bookingCode, authenticated ? callerUsername : "guest");
        return toModel(yogaBookingRepository.save(entity));
    }

    @Transactional(readOnly = true)
    public YogaBookingModel findByCode(String bookingCode) {
        return toModel(getEntity(bookingCode));
    }

    /**
     * Booked slot count per (classCode, date) inside a window, for calendar
     * and list assembly.
     */
    @Transactional(readOnly = true)
    public Map<String, Integer> countBookedByEnvRange(String envId, LocalDate from, LocalDate to) {
        Map<String, Integer> result = new HashMap<>();
        for (Object[] row : yogaBookingRepository.countBookedByEnvRange(envId, from, to)) {
            result.put(slotKey((String) row[0], row[1]), ((Number) row[2]).intValue());
        }
        return result;
    }

    /**
     * Open bookings of one account buyer inside an env window, keyed the same
     * way, so the calendar can highlight "my slots".
     */
    @Transactional(readOnly = true)
    public Map<String, YogaBookingModel> findOpenByBuyerInRange(String envId, String buyerUsername,
            LocalDate from, LocalDate to) {
        Map<String, YogaBookingModel> result = new HashMap<>();
        if (buyerUsername == null || buyerUsername.isBlank()) {
            return result;
        }
        for (YogaBooking b : yogaBookingRepository.findOpenByBuyerInRange(envId, buyerUsername, from, to)) {
            result.put(slotKey(b.getYogaClass().getClassCode(), b.getBookingDate()), toModel(b));
        }
        return result;
    }

    @Transactional(readOnly = true)
    public List<YogaBookingModel> findByEnvAndRange(String envId, LocalDate from, LocalDate to) {
        return yogaBookingRepository.findByEnvAndDateRange(envId, from, to).stream()
                .map(this::toModel)
                .toList();
    }

    /**
     * Registered buyers of one occurrence, newest name first: the seller
     * drill-down behind a calendar cell.
     */
    @Transactional(readOnly = true)
    public List<YogaBookingModel> findAttendeesBySlot(String classCode, LocalDate date) {
        return yogaBookingRepository.findAttendeesBySlot(classCode, date).stream()
                .map(this::toModel)
                .toList();
    }

    @Transactional(readOnly = true)
    public long countPlanBookingsOnDate(String buyerUsername, LocalDate date) {
        return yogaBookingRepository.countPlanBookingsOnDate(buyerUsername, date);
    }

    private YogaBooking getEntity(String bookingCode) {
        return yogaBookingRepository.findByBookingCode(bookingCode)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found: " + bookingCode));
    }

    private YogaBooking getEntityForUpdate(String bookingCode) {
        return yogaBookingRepository.findByBookingCodeForUpdate(bookingCode)
                .orElseThrow(() -> new ResourceNotFoundException("Booking not found: " + bookingCode));
    }

    private void clearConfirmCapability(YogaBooking entity) {
        entity.setPaymentConfirmHash(null);
        entity.setPaymentConfirmExpiresAt(null);
        entity.setPaymentConfirmConsumedAt(null);
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                out.append(Character.forDigit((b >> 4) & 0xF, 16));
                out.append(Character.forDigit(b & 0xF, 16));
            }
            return out.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    /**
     * Calendar/list slot key. The projected booking date arrives as a
     * java.time.LocalDate from Hibernate 6 (older drivers gave java.sql.Date),
     * so both are normalised to the ISO yyyy-MM-dd string the domain uses.
     */
    public static String slotKey(String classCode, Object dateValue) {
        String iso = dateValue instanceof java.sql.Date
                ? ((java.sql.Date) dateValue).toLocalDate().toString()
                : String.valueOf(dateValue);
        return classCode + "|" + iso;
    }

    public YogaBookingModel toModel(YogaBooking entity) {
        YogaClass yogaClass = entity.getYogaClass();
        return YogaBookingModel.builder()
                .bookingCode(entity.getBookingCode())
                .classCode(yogaClass.getClassCode())
                .title(yogaClass.getTitle())
                .coach(yogaClass.getCoach())
                .date(entity.getBookingDate() == null ? null : entity.getBookingDate().toString())
                .startTime(CoreYogaClassService.format(yogaClass.getStartTime()))
                .endTime(CoreYogaClassService.format(yogaClass.getEndTime()))
                .buyerUsername(entity.getBuyerUsername())
                .buyerName(entity.getBuyerName())
                .sellerPlanId(entity.getSellerPlanId())
                .paymentMode(entity.getPaymentMode())
                .status(entity.getStatus())
                .paid(entity.isPaid())
                .attended(entity.isAttended())
                .bookedBy(entity.getBookedBy())
                .bookedAt(entity.getCreatedAt() == null
                        ? null
                        : BOOKED_AT_FORMAT.format(entity.getCreatedAt().toLocalDateTime()))
                .note(entity.getNote())
                .build();
    }
}
