package com.qrpublic.apartment.core.service;

import com.qrpublic.apartment.core.model.PlanGateModel;
import com.qrpublic.apartment.entity.PaymentPlan;
import com.qrpublic.apartment.entity.PaymentPlanUser;
import com.qrpublic.apartment.entity.User;
import com.qrpublic.apartment.repository.PaymentPlanRepository;
import com.qrpublic.apartment.repository.PaymentPlanUserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Date;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * Why the account-wide gate refuses, when several plans exist.
 *
 * The reported bug: a seller holding one plan that ended and one plan that is
 * still running but has every link occupied was told "Your plan has ended",
 * even though the running plan was the real obstacle. The verdict must name
 * the running plan's quota, and only fall back to "expired" when no plan's
 * window still covers now.
 */
@ExtendWith(MockitoExtension.class)
class CorePaymentPlanBlockedReasonTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 5, 15, 56);
    private static final Timestamp NOW_TS = Timestamp.valueOf(NOW);

    @Mock
    private PaymentPlanRepository paymentPlanRepository;
    @Mock
    private PaymentPlanUserRepository paymentPlanUserRepository;
    @Mock
    private CoreUserService coreUserService;
    @Mock
    private CoreTimezoneService coreTimezoneService;
    @InjectMocks
    private CorePaymentPlanService service;

    private static User seller() {
        User user = new User();
        user.setUserName("seller-1");
        user.setName("Seller One");
        return user;
    }

    private static PaymentPlanUser assignment(String code, String active, String ended, int quota, int used) {
        PaymentPlan plan = new PaymentPlan();
        plan.setPlanCode("plan-" + code);
        plan.setFee(BigDecimal.valueOf(3000));
        plan.setPlanDay(1);
        plan.setEnvCount(quota);
        plan.setPlanState("ACTIVE");
        plan.setPlanGroup("PRODUCT");

        PaymentPlanUser assignment = new PaymentPlanUser();
        assignment.setPlanUserCode(code);
        assignment.setUser(seller());
        assignment.setPlan(plan);
        assignment.setPlanState("ACTIVE");
        assignment.setEnvQuota(quota);
        assignment.setUsedCount(used);
        assignment.setActiveDate(Timestamp.valueOf(LocalDateTime.parse(active)));
        assignment.setEndedDate(Timestamp.valueOf(LocalDateTime.parse(ended)));
        return assignment;
    }

    @Test
    void reportsQuotaExhaustionWhenARunningPlanHasNoSlotLeft() {
        PaymentPlanUser ended = assignment("pu-ended", "2026-12-03T00:00", "2026-12-04T00:00", 1, 0);
        PaymentPlanUser runningFull = assignment("pu-running", "2026-11-25T00:00", "2026-12-09T00:00", 1, 1);

        when(coreTimezoneService.getNow()).thenReturn(Date.from(NOW_TS.toInstant()));
        when(paymentPlanUserRepository.findActiveByUserName("seller-1"))
                .thenReturn(List.of(ended, runningFull));
        when(paymentPlanUserRepository.findUsableActiveByUserName("seller-1", NOW_TS))
                .thenReturn(List.of());

        PlanGateModel gate = service.evaluate("seller-1");

        assertThat(gate.isAllowed()).isFalse();
        assertThat(gate.getReason()).isEqualTo(PlanGateModel.REASON_QUOTA_EXHAUSTED);
        assertThat(gate.getPlanUserCode()).isEqualTo("pu-running");
        assertThat(gate.getEndedDate()).isEqualTo("2026-12-09 00:00:00");
    }

    @Test
    void reportsExpiryWhenNoPlanWindowCoversNow() {
        PaymentPlanUser ended = assignment("pu-ended", "2026-12-03T00:00", "2026-12-04T00:00", 1, 1);

        when(coreTimezoneService.getNow()).thenReturn(Date.from(NOW_TS.toInstant()));
        when(paymentPlanUserRepository.findActiveByUserName("seller-1"))
                .thenReturn(List.of(ended));
        when(paymentPlanUserRepository.findUsableActiveByUserName("seller-1", NOW_TS))
                .thenReturn(List.of());

        PlanGateModel gate = service.evaluate("seller-1");

        assertThat(gate.getReason()).isEqualTo(PlanGateModel.REASON_EXPIRED);
        assertThat(gate.getEndedDate()).isEqualTo("2026-12-04 00:00:00");
    }

    @Test
    void reportsNotStartedWhenTheOnlyPlanBeginsLater() {
        PaymentPlanUser later = assignment("pu-later", "2026-12-10T00:00", "2026-12-11T00:00", 1, 0);

        when(coreTimezoneService.getNow()).thenReturn(Date.from(NOW_TS.toInstant()));
        when(paymentPlanUserRepository.findActiveByUserName("seller-1"))
                .thenReturn(List.of(later));
        when(paymentPlanUserRepository.findUsableActiveByUserName("seller-1", NOW_TS))
                .thenReturn(List.of());

        PlanGateModel gate = service.evaluate("seller-1");

        assertThat(gate.getReason()).isEqualTo(PlanGateModel.REASON_NOT_STARTED);
        assertThat(gate.getActiveDate()).isEqualTo("2026-12-10 00:00:00");
    }
}
