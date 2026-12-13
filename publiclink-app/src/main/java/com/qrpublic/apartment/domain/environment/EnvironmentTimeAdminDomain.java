package com.qrpublic.apartment.domain.environment;

import com.qrpublic.apartment.constant.LinkConstant;
import com.qrpublic.apartment.core.linkBuilder.LinkSlugService;
import com.qrpublic.apartment.core.model.LinkModel;
import com.qrpublic.apartment.core.model.PlanGateModel;
import com.qrpublic.apartment.core.model.UserModel;
import com.qrpublic.apartment.core.service.CorePaymentPlanService;
import com.qrpublic.apartment.core.service.CoreSaleEnvironmentService;
import com.qrpublic.apartment.core.service.CoreTimezoneService;
import com.qrpublic.apartment.core.service.CoreUserService;
import com.qrpublic.apartment.entity.Product;
import com.qrpublic.apartment.entity.SaleEnvironment;
import com.qrpublic.apartment.exception.ApplicationException;
import com.qrpublic.apartment.requestmodel.SaleEnvDTO;
import com.qrpublic.apartment.saleenv.convertor.SaleEnvConvertor;
import com.qrpublic.apartment.saleenv.request.ActivateEnvironmentRequest;
import com.qrpublic.apartment.saleenv.request.DeactivateEnvironmentRequest;
import com.qrpublic.apartment.saleenv.request.ExtendEnvironmentRequest;
import com.qrpublic.apartment.service.LinkService;
import com.qrpublic.apartment.util.DateUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.sql.Timestamp;
import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * Admin control of an environment's live window: activate a closed link for a
 * chosen start plus a number of hours, deactivate a running one (immediately or
 * at a chosen instant), and extend a running one against a selected plan.
 *
 * <p>
 * The rule the seller-facing window editor could not express: a link is paid
 * for
 * by a plan assignment, so every one of these actions runs through a plan. The
 * environment must be linked to an ACTIVE plan of its owner, and the new
 * closing
 * time must fit inside that plan's {@code ended_date} — the payment deadline,
 * which these methods only ever read, never move. Extending the sale therefore
 * needs a plan that covers it; a later deadline is a plan purchase, not an
 * environment edit.
 *
 * <p>
 * Slot accounting follows the link: extending onto a different assignment
 * returns the slot the running link holds and spends one on the new row, while
 * activating spends one and returns nothing, because closing a link already
 * gave
 * its slot back. Either way "N links at a time" stays true while the admin
 * works.
 *
 * <p>
 * Everything here throws {@link ApplicationException} instead of returning a
 * failed Result: a failed Result renders an empty body through
 * ResponseEntityConvertor, which would hide the refusal reason from the admin
 * dialog.
 */
@Slf4j
@Component
public class EnvironmentTimeAdminDomain {

    private static final long HOUR_MILLIS = 3_600_000L;

    @Autowired
    private com.qrpublic.apartment.repository.SaleEnvironmentRepository saleEnvironmentRepository;

    @Autowired
    private CoreSaleEnvironmentService coreSaleEnvironmentService;

    @Autowired
    private CorePaymentPlanService corePaymentPlanService;

    @Autowired
    private CoreTimezoneService coreTimezoneService;

    @Autowired
    private LinkService linkService;

    @Autowired
    private LinkSlugService linkSlugService;

    @Autowired
    private CoreUserService coreUserService;

    // ------------------------------------------------------------------ actions

    /**
     * Brings a closed link back to life from a chosen start, open for a chosen
     * number of hours. The closing stamp is cleared (the column is not
     * JPA-writable) and the public link is re-minted, because the token in the
     * shared URL was minted to expire at the old end.
     */
    @Transactional
    public SaleEnvDTO activate(ActivateEnvironmentRequest request) {
        if (request == null || !StringUtils.hasText(request.getRequestUuid())) {
            throw new ApplicationException("requestUuid is required.", 400);
        }
        SaleEnvironment env = findEnvironment(request.getRequestUuid());
        final Timestamp now = now();
        if (env.isState() && env.getWillEndedAt() != null && env.getWillEndedAt().after(now)) {
            throw new ApplicationException("This product link is already running.", 400);
        }
        if (request.getDurationHours() == null || request.getDurationHours() <= 0) {
            throw new ApplicationException("The number of hours must be at least 1.", 400);
        }

        final String owner = requireOwner(env);
        final String planCode = requirePlanCode(request.getPlanUserCode());
        // A closed link already returned its slot, so activating always spends one.
        PlanGateModel gate = requirePlan(owner, planCode, null, true);
        final Timestamp start = request.getStartAt() == null ? now : new Timestamp(request.getStartAt());
        final Timestamp end = new Timestamp(start.getTime() + request.getDurationHours() * HOUR_MILLIS);
        requireWithinDeadline(end, planCode);

        final String previousPlan = env.getPlanUserCode();
        // A closed link already returned its slot when the expire path closed it,
        // so activating spends one and must not release anything - releasing here
        // would hand the plan a second slot it never gave back.
        if (previousPlan != null && !previousPlan.equals(planCode)) {
            log.info("Environment [{}] moves from plan [{}] to [{}] on activation",
                    reqUuidOf(env), previousPlan, planCode);
        }
        corePaymentPlanService.consumeOne(owner, null, planCode);

        final String link = mintLink(reqUuidOf(env), owner, end);
        env.setState(true);
        env.setWillStartedAt(start);
        env.setWillEndedAt(end);
        env.setPublicLink(link);
        // The shared slug is minted once and survives every re-mint: an old
        // /s/<slug> keeps working across activations, which is what makes it a
        // stable address for clients and search engines.
        if (!StringUtils.hasText(env.getSlug())) {
            env.setSlug(linkSlugService.mintSlug(displayNameOf(env, owner), firstProductNameOf(env)));
        }
        env.setPlanUserCode(planCode);
        saleEnvironmentRepository.saveAndFlush(env);
        // ended_at is mapped updatable = false: only this update can release the
        // link from the closing time the scheduler stamped on it.
        coreSaleEnvironmentService.clearEndedAt(env.getEnvId());
        env.setEndedAt(null);
        log.info("Admin activated environment [{}] plan [{}] from {} to {} ({} h, gate {})",
                reqUuidOf(env), planCode, start, end, request.getDurationHours(), gate.getReason());
        return SaleEnvConvertor.buildEnvDTO(env).build();
    }

    /**
     * Closes a running link: immediately when no future instant is given (which
     * stamps ended_at and returns the plan slot), or by moving the planned end
     * and letting the daily scheduler close it then.
     */
    @Transactional
    public SaleEnvDTO deactivate(DeactivateEnvironmentRequest request) {
        if (request == null || !StringUtils.hasText(request.getRequestUuid())) {
            throw new ApplicationException("requestUuid is required.", 400);
        }
        SaleEnvironment env = findEnvironment(request.getRequestUuid());
        final Timestamp now = now();
        if (!env.isState()) {
            throw new ApplicationException("This product link is already inactive.", 400);
        }
        final Timestamp end = request.getEndAt() == null ? now : new Timestamp(request.getEndAt());
        if (!end.after(now)) {
            env.setWillEndedAt(now);
            saleEnvironmentRepository.save(env);
            coreSaleEnvironmentService.expireEnvironment(env.getEnvId(), now);
            env.setState(false);
            log.info("Admin closed environment [{}] immediately", reqUuidOf(env));
        } else {
            env.setWillEndedAt(end);
            saleEnvironmentRepository.save(env);
            log.info("Admin scheduled environment [{}] to close at {}", reqUuidOf(env), end);
        }
        return SaleEnvConvertor.buildEnvDTO(env).build();
    }

    /**
     * Moves a running link's closing time later (or to an absolute instant),
     * bounded by the payment deadline of the plan it is charged to. The plan row
     * is never written.
     */
    @Transactional
    public SaleEnvDTO extend(ExtendEnvironmentRequest request) {
        if (request == null || !StringUtils.hasText(request.getRequestUuid())) {
            throw new ApplicationException("requestUuid is required.", 400);
        }
        SaleEnvironment env = findEnvironment(request.getRequestUuid());
        final Timestamp now = now();
        final Timestamp currentEnd = env.getWillEndedAt();
        if (!env.isState() || (currentEnd != null && !currentEnd.after(now))) {
            throw new ApplicationException("This sale is already closed.", 400);
        }

        final Timestamp newEnd = resolveEnd(request, currentEnd, now);
        if (!newEnd.after(now)) {
            throw new ApplicationException("The new end time must be in the future.", 400);
        }

        final String owner = requireOwner(env);
        final String planCode = StringUtils.hasText(request.getPlanUserCode())
                ? request.getPlanUserCode().trim()
                : env.getPlanUserCode();
        if (!StringUtils.hasText(planCode)) {
            throw new ApplicationException(
                    "This product link is not charged to a payment plan. Pick the plan to extend it against.",
                    400);
        }
        final boolean movesPlan = !planCode.equals(env.getPlanUserCode());
        requirePlan(owner, planCode, env.getPlanUserCode(), movesPlan);
        requireWithinDeadline(newEnd, planCode);

        if (movesPlan) {
            if (StringUtils.hasText(env.getPlanUserCode())) {
                corePaymentPlanService.releaseOne(env.getPlanUserCode());
            }
            corePaymentPlanService.consumeOne(owner, null, planCode);
            env.setPlanUserCode(planCode);
        }
        if (currentEnd == null || newEnd.after(currentEnd)) {
            env.setPublicLink(mintLink(reqUuidOf(env), owner, newEnd));
        }
        env.setWillEndedAt(newEnd);
        saleEnvironmentRepository.save(env);
        log.info("Admin extended environment [{}] to {} against plan [{}]",
                reqUuidOf(env), newEnd, planCode);
        return SaleEnvConvertor.buildEnvDTO(env).build();
    }

    // ------------------------------------------------------------------ helpers

    private Timestamp resolveEnd(ExtendEnvironmentRequest request, Timestamp currentEnd, Timestamp now) {
        if (request.getEndAt() != null) {
            return new Timestamp(request.getEndAt());
        }
        if (request.getDurationHours() != null && request.getDurationHours() > 0) {
            Timestamp base = currentEnd != null && currentEnd.after(now) ? currentEnd : now;
            return new Timestamp(base.getTime() + request.getDurationHours() * HOUR_MILLIS);
        }
        throw new ApplicationException("An end time or a number of hours is required.", 400);
    }

    /**
     * Verdict of the plan the link is charged to. A link being extended or
     * reactivated in place must not be refused because its own running slot
     * fills the plan's quota — that slot is the one it is about to keep using.
     */
    private PlanGateModel requirePlan(String owner, String planCode, String heldPlanCode, boolean needsSlot) {
        PlanGateModel gate = corePaymentPlanService.evaluateAssignment(owner, planCode, null);
        if (gate.isAllowed()) {
            return gate;
        }
        boolean samePlan = planCode.equals(heldPlanCode);
        if (samePlan && !needsSlot && PlanGateModel.REASON_QUOTA_EXHAUSTED.equals(gate.getReason())) {
            return gate;
        }
        throw new ApplicationException(gate.getMessage(), 403);
    }

    /** The new closing time has to stay inside the plan's payment deadline. */
    private void requireWithinDeadline(Timestamp end, String planCode) {
        Date deadline = corePaymentPlanService.findAssignmentDeadline(planCode);
        if (deadline == null) {
            throw new ApplicationException("The selected plan has no end date, so it cannot cover this window.",
                    403);
        }
        if (end.getTime() > deadline.getTime()) {
            throw new ApplicationException("The end time cannot be later than the plan's payment deadline ("
                    + DateUtils.dateToLocalTimeString(deadline) + "). Extend the plan first.", 400);
        }
    }

    private SaleEnvironment findEnvironment(String requestUuid) {
        return saleEnvironmentRepository.findByRequestReqUuid(requestUuid.trim())
                .orElseThrow(() -> new ApplicationException("Environment not found.", 404));
    }

    private static String requireOwner(SaleEnvironment env) {
        String owner = env.getRequest() == null ? null : env.getRequest().getSellerName();
        if (!StringUtils.hasText(owner)) {
            throw new ApplicationException("This product link has no seller account, so it cannot be charged "
                    + "to a payment plan.", 403);
        }
        return owner.trim();
    }

    private static String requirePlanCode(String planCode) {
        if (!StringUtils.hasText(planCode)) {
            throw new ApplicationException("A payment plan has to be selected.", 400);
        }
        return planCode.trim();
    }

    private static String reqUuidOf(SaleEnvironment env) {
        return env.getRequest() == null ? null : env.getRequest().getReqUUID();
    }

    /**
     * Public link minted to expire with the sale, so the shared address keeps
     * promising exactly what it delivers.
     */
    private String mintLink(String requestUuid, String owner, Timestamp end) {
        LinkModel model = linkService.generateSecureUrlUntil(
                requestUuid, Map.of(LinkConstant.PARAM_USERNAME, owner), end);
        return model.getToken();
    }

    /**
     * Seller display name for the slug: the business user row when it has one,
     * the username otherwise (legacy rows and service-account sellers).
     */
    private String displayNameOf(SaleEnvironment env, String username) {
        UserModel user = username == null ? null : coreUserService.findByUsername(username);
        return user != null && StringUtils.hasText(user.getName()) ? user.getName() : username;
    }

    private String firstProductNameOf(SaleEnvironment env) {
        List<Product> products = env.getRequest() != null ? env.getRequest().getProducts() : null;
        return products == null || products.isEmpty() ? null : products.get(0).getProductName();
    }

    private Timestamp now() {
        return new Timestamp(coreTimezoneService.getNow().getTime());
    }
}
