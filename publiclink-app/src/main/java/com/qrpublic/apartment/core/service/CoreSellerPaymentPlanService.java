package com.qrpublic.apartment.core.service;

import com.qrpublic.apartment.core.model.SellerPlanModel;
import com.qrpublic.apartment.entity.SaleEnvironment;
import com.qrpublic.apartment.entity.SellerPaymentPlan;
import com.qrpublic.apartment.exception.ApplicationException;
import com.qrpublic.apartment.exception.ResourceNotFoundException;
import com.qrpublic.apartment.repository.SaleEnvironmentRepository;
import com.qrpublic.apartment.repository.SellerPaymentPlanRepository;
import com.qrpublic.apartment.util.DateUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * Core layer for seller-defined buyer payment plans. DAYS packages are fixed
 * calendar windows beginning on their creation date; BOOKINGS packages consume
 * one unit per reservation. Booking writes run under a pessimistic row lock so
 * concurrent requests cannot oversell a booking-count package.
 *
 * A buyer may hold SEVERAL plans on the same page (they can pay for more
 * classes), so nothing here assumes one plan per buyer: a new DAYS package
 * continues after the latest still-valid window instead of overlapping it, and
 * every lookup that used to return "the" plan now picks the one that covers the
 * date being asked about.
 */
@Slf4j
@Service
public class CoreSellerPaymentPlanService {

    @Autowired
    private SellerPaymentPlanRepository sellerPaymentPlanRepository;

    @Autowired
    private SaleEnvironmentRepository saleEnvironmentRepository;

    @Autowired
    private CoreTimezoneService coreTimezoneService;

    @Transactional
    public SellerPlanModel createPlan(String envId, String sellerUsername, String buyerName,
            String buyerUsername, String buyerEmail, int totalDays, BigDecimal amountVnd, String quotaType) {
        SaleEnvironment env = saleEnvironmentRepository.findById(envId)
                .orElseThrow(() -> new ResourceNotFoundException("Environment not found: " + envId));
        if (totalDays <= 0) {
            throw new ApplicationException("The plan must cover at least one day or booking.", 400);
        }

        SellerPaymentPlan plan = new SellerPaymentPlan();
        plan.setSellerPlanCode(UUID.randomUUID().toString());
        plan.setSaleEnvironment(env);
        plan.setSellerUsername(sellerUsername);
        plan.setBuyerName(buyerName);
        plan.setBuyerUsername(buyerUsername);
        plan.setBuyerEmail(buyerEmail);
        plan.setTotalDays(totalDays);
        plan.setUsedDays(0);
        plan.setUsedBookings(0);
        plan.setQuotaType(normalizeQuotaType(quotaType));
        if (SellerPaymentPlan.QUOTA_DAYS.equals(plan.getQuotaType())) {
            setWindowFrom(plan, nextStartFor(envId, buyerUsername));
        }
        plan.setAmountVnd(amountVnd);
        plan.setState("ACTIVE");
        return toModel(sellerPaymentPlanRepository.save(plan));
    }

    /**
     * Start date of a new DAYS package for a buyer who may already own plans on
     * this page. A package that is still valid - today is not after its
     * valid_until - must not be overlapped, so the new window opens the day
     * after the latest such end date. An expired history, or a booking-count
     * one that has no window at all, starts today as usual.
     */
    private LocalDate nextStartFor(String envId, String buyerUsername) {
        LocalDate today = coreTimezoneService.getToday();
        return sellerPaymentPlanRepository.findByEnvIdAndBuyerUsername(envId, buyerUsername).stream()
                .filter(existing -> SellerPaymentPlan.QUOTA_DAYS.equals(existing.getQuotaType()))
                .map(SellerPaymentPlan::getValidUntil)
                .filter(until -> until != null && !today.isAfter(until))
                .max(Comparator.naturalOrder())
                .map(until -> until.plusDays(1))
                .orElse(today);
    }

    /**
     * Seller tops up / edits the plan: quota, amount and unit; the buyer
     * identity stays fixed. A unit may only change before the package starts:
     * a DAYS package starts on creation, a BOOKINGS package on its first used
     * unit. Extending a DAYS package keeps its original start date.
     */
    @Transactional
    public SellerPlanModel updatePlan(String sellerPlanCode, Integer totalDays, BigDecimal amountVnd,
            String buyerEmail, String state, String quotaType) {
        SellerPaymentPlan plan = getByCode(sellerPlanCode);
        LocalDate today = coreTimezoneService.getToday();
        if (quotaType != null && !quotaType.isBlank()) {
            String wanted = normalizeQuotaType(quotaType);
            if (!wanted.equals(plan.getQuotaType())) {
                boolean dateWindowStarted = SellerPaymentPlan.QUOTA_DAYS.equals(plan.getQuotaType())
                        && plan.getValidFrom() != null && !plan.getValidFrom().isAfter(today);
                if (dateWindowStarted || plan.getUsedDays() > 0 || plan.getUsedBookings() > 0) {
                    throw new ApplicationException(
                            "The package unit cannot change once the package has started.", 400);
                }
                plan.setQuotaType(wanted);
            }
        }
        if (totalDays != null) {
            if (totalDays <= 0) {
                throw new ApplicationException("Total must be at least one.", 400);
            }
            if (totalDays < usedOf(plan, today)) {
                throw new ApplicationException("Total cannot go below the "
                        + unitName(plan) + " already used.", 400);
            }
            plan.setTotalDays(totalDays);
        }
        if (SellerPaymentPlan.QUOTA_DAYS.equals(plan.getQuotaType())) {
            // Migration and creation both set valid_from. The fallback only
            // protects an old row if the application starts before Liquibase.
            if (plan.getValidFrom() == null) {
                plan.setValidFrom(today);
            }
            plan.setValidUntil(plan.getValidFrom().plusDays(plan.getTotalDays() - 1L));
        } else {
            plan.setValidFrom(null);
            plan.setValidUntil(null);
        }
        if (amountVnd != null) {
            plan.setAmountVnd(amountVnd);
        }
        if (buyerEmail != null) {
            plan.setBuyerEmail(buyerEmail.isBlank() ? null : buyerEmail.trim());
        }
        if (state != null && !state.isBlank()) {
            plan.setState(state.toUpperCase());
        }
        plan.setUpdatedAt(new Timestamp(System.currentTimeMillis()));
        return toModel(sellerPaymentPlanRepository.save(plan));
    }

    public static String normalizeQuotaType(String quotaType) {
        return SellerPaymentPlan.QUOTA_BOOKINGS.equalsIgnoreCase(quotaType == null ? "" : quotaType.trim())
                ? SellerPaymentPlan.QUOTA_BOOKINGS
                : SellerPaymentPlan.QUOTA_DAYS;
    }

    /** Units used so far, counted in the unit this plan uses. */
    private static int usedOf(SellerPaymentPlan plan, LocalDate today) {
        if (SellerPaymentPlan.QUOTA_BOOKINGS.equals(plan.getQuotaType())) {
            return plan.getUsedBookings();
        }
        if (plan.getValidFrom() == null) {
            // Pre-migration fallback; changeset 041 gives every stored DAYS row
            // a window, and every newly created row gets one above.
            return Math.max(0, Math.min(plan.getTotalDays(), plan.getUsedDays()));
        }
        long elapsed = ChronoUnit.DAYS.between(plan.getValidFrom(), today);
        return (int) Math.max(0, Math.min(plan.getTotalDays(), elapsed));
    }

    private static String unitName(SellerPaymentPlan plan) {
        return SellerPaymentPlan.QUOTA_BOOKINGS.equals(plan.getQuotaType()) ? "bookings" : "days";
    }

    private static void setWindowFrom(SellerPaymentPlan plan, LocalDate start) {
        plan.setValidFrom(start);
        plan.setValidUntil(start.plusDays(plan.getTotalDays() - 1L));
    }

    @Transactional(readOnly = true)
    public List<SellerPlanModel> findPlansByEnv(String envId) {
        return sellerPaymentPlanRepository.findByEnvId(envId).stream()
                .map(this::toModel)
                .toList();
    }

    @Transactional(readOnly = true)
    public SellerPlanModel findByCode(String sellerPlanCode) {
        return toModel(getByCode(sellerPlanCode));
    }

    @Transactional(readOnly = true)
    public SellerPlanModel findByEnvAndBuyer(String envId, String buyerUsername) {
        return findPlanForDate(envId, buyerUsername, coreTimezoneService.getToday());
    }

    /** Every plan this buyer holds on this page, oldest first. */
    @Transactional(readOnly = true)
    public List<SellerPlanModel> findPlansByEnvAndBuyer(String envId, String buyerUsername) {
        return sellerPaymentPlanRepository.findByEnvIdAndBuyerUsername(envId, buyerUsername).stream()
                .map(this::toModel)
                .toList();
    }

    /**
     * The plan that can pay for a class on {@code date}. An active plan with
     * quota left wins; otherwise the first plan whose window covers the date is
     * returned anyway so the caller can still explain WHY it cannot be used
     * (not active / exhausted) instead of claiming the buyer has no plan.
     */
    @Transactional(readOnly = true)
    public SellerPlanModel findPlanForDate(String envId, String buyerUsername, LocalDate date) {
        LocalDate day = date == null ? coreTimezoneService.getToday() : date;
        List<SellerPlanModel> covering = findPlansByEnvAndBuyer(envId, buyerUsername).stream()
                .filter(plan -> coversDate(plan, day))
                .toList();
        return covering.stream()
                .filter(plan -> "ACTIVE".equals(plan.getState()) && plan.getRemainingDays() > 0)
                .findFirst()
                .orElseGet(() -> covering.isEmpty() ? null : covering.get(0));
    }

    /** BOOKINGS packages have no window, so any date is acceptable. */
    private static boolean coversDate(SellerPlanModel plan, LocalDate day) {
        if (plan.countsBookings()) {
            return true;
        }
        if (plan.getValidFrom() == null || plan.getValidUntil() == null) {
            return false;
        }
        return !day.isBefore(LocalDate.parse(plan.getValidFrom()))
                && !day.isAfter(LocalDate.parse(plan.getValidUntil()));
    }

    @Transactional(readOnly = true)
    public List<SellerPlanModel> findActivePlansByBuyer(String buyerUsername) {
        return sellerPaymentPlanRepository.findActiveByBuyerUsername(buyerUsername).stream()
                .map(this::toModel)
                .toList();
    }

    /**
     * Reserve one booking under a row lock. DAYS packages do not charge a day:
     * their countdown is elapsed calendar time, and the requested class date
     * must fall inside the inclusive validity window. BOOKINGS packages keep
     * their per-booking quota; {@code newDay} only maintains their informational
     * distinct-date counter.
     */
    @Transactional
    public Long consumeQuota(String sellerPlanCode, boolean newDay, LocalDate bookingDate) {
        SellerPaymentPlan plan = sellerPaymentPlanRepository.findBySellerPlanCodeForUpdate(sellerPlanCode)
                .orElseThrow(() -> new ResourceNotFoundException("Seller plan not found: " + sellerPlanCode));
        if (!"ACTIVE".equals(plan.getState())) {
            throw new ApplicationException("This buyer's payment plan is not active.", 403);
        }
        if (bookingDate == null) {
            throw new ApplicationException("A booking date is required.", 400);
        }

        LocalDate today = coreTimezoneService.getToday();
        if (SellerPaymentPlan.QUOTA_DAYS.equals(plan.getQuotaType())) {
            if (plan.getValidFrom() == null || plan.getValidUntil() == null) {
                throw new ApplicationException(
                        "This date package has no validity window. Ask the seller to update it.", 400);
            }
            if (bookingDate.isBefore(plan.getValidFrom())) {
                throw new ApplicationException("The buyer's date package is not valid until "
                        + plan.getValidFrom() + ".", 403);
            }
            if (bookingDate.isAfter(plan.getValidUntil())) {
                throw new ApplicationException("The buyer's date package ended on "
                        + plan.getValidUntil() + ".", 403);
            }
        }

        int used = usedOf(plan, today);
        if (used >= plan.getTotalDays()) {
            throw new ApplicationException("The buyer's payment plan has no " + unitName(plan) + " left ("
                    + used + "/" + plan.getTotalDays() + ").", 403);
        }
        if (SellerPaymentPlan.QUOTA_BOOKINGS.equals(plan.getQuotaType()) && newDay) {
            plan.setUsedDays(plan.getUsedDays() + 1);
        }
        plan.setUsedBookings(plan.getUsedBookings() + 1);
        plan.setUpdatedAt(new Timestamp(System.currentTimeMillis()));
        sellerPaymentPlanRepository.save(plan);
        log.info("Reserved plan [{}] unit [{}] for buyer [{}], used={}/{}, bookings={}",
                sellerPlanCode, plan.getQuotaType(), plan.getBuyerUsername(),
                used, plan.getTotalDays(), plan.getUsedBookings());
        return plan.getSellerPlanId();
    }

    /**
     * Return quota for a cancelled PLAN booking. The booking count always
     * drops. Elapsed calendar days in a DAYS package can never be restored;
     * only a BOOKINGS package returns its informational distinct-date unit.
     * Never fails the cancel when the plan row is gone (historical booking).
     */
    @Transactional
    public void refundQuota(Long sellerPlanId, boolean lastOfDay) {
        if (sellerPlanId == null) {
            return;
        }
        sellerPaymentPlanRepository.findById(sellerPlanId).ifPresent(plan -> {
            if (plan.getUsedBookings() > 0) {
                plan.setUsedBookings(plan.getUsedBookings() - 1);
            }
            if (SellerPaymentPlan.QUOTA_BOOKINGS.equals(plan.getQuotaType())
                    && lastOfDay && plan.getUsedDays() > 0) {
                plan.setUsedDays(plan.getUsedDays() - 1);
            }
            plan.setUpdatedAt(new Timestamp(System.currentTimeMillis()));
            sellerPaymentPlanRepository.save(plan);
            log.info("Refunded booking quota for plan id {}, unit {}, days={}/{}, bookings={}", sellerPlanId,
                    plan.getQuotaType(), plan.getUsedDays(), plan.getTotalDays(), plan.getUsedBookings());
        });
    }

    private SellerPaymentPlan getByCode(String sellerPlanCode) {
        return sellerPaymentPlanRepository.findBySellerPlanCode(sellerPlanCode)
                .orElseThrow(() -> new ResourceNotFoundException("Seller plan not found: " + sellerPlanCode));
    }

    public SellerPlanModel toModel(SellerPaymentPlan plan) {
        LocalDate today = coreTimezoneService.getToday();
        int used = usedOf(plan, today);
        boolean days = SellerPaymentPlan.QUOTA_DAYS.equals(plan.getQuotaType());
        boolean expired = days && plan.getValidUntil() != null && today.isAfter(plan.getValidUntil());
        // The read surface decides ACTIVE vs INACTIVE from the validity date, so
        // a window that has already elapsed can never look active to the seller.
        String state = expired ? "INACTIVE" : plan.getState();
        return SellerPlanModel.builder()
                .sellerPlanCode(plan.getSellerPlanCode())
                .envId(plan.getSaleEnvironment().getEnvId())
                .sellerUsername(plan.getSellerUsername())
                .buyerName(plan.getBuyerName())
                .buyerUsername(plan.getBuyerUsername())
                .buyerEmail(plan.getBuyerEmail())
                .totalDays(plan.getTotalDays())
                .usedDays(days ? used : plan.getUsedDays())
                .usedBookings(plan.getUsedBookings())
                .quotaType(plan.getQuotaType())
                .remainingDays(Math.max(0, plan.getTotalDays() - used))
                .validFrom(days && plan.getValidFrom() != null ? plan.getValidFrom().toString() : null)
                .validUntil(days && plan.getValidUntil() != null ? plan.getValidUntil().toString() : null)
                .expired(expired)
                .amountVnd(plan.getAmountVnd())
                .state(state)
                .createdAt(DateUtils.dateToString(plan.getCreatedAt()))
                .build();
    }
}
