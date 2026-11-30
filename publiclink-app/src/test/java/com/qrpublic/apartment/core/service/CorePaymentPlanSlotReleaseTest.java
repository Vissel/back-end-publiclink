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
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A plan sells "N environments at a time", so a slot held by a link that ended
 * must come back: closing a sale inside the paid window has to leave room for
 * the replacement link. These tests pin the release, the selected-plan consume
 * and the per-assignment verdict the wizards show.
 */
@ExtendWith(MockitoExtension.class)
class CorePaymentPlanSlotReleaseTest {

    private static final Timestamp TODAY = Timestamp.valueOf(LocalDate.now().atStartOfDay());
    private static final Timestamp START = Timestamp.valueOf(LocalDate.now().minusDays(1).atStartOfDay());
    private static final Timestamp END = Timestamp.valueOf(LocalDate.now().plusDays(2).atStartOfDay());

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

    private static PaymentPlan plan(String code, int quota) {
        PaymentPlan plan = new PaymentPlan();
        plan.setPlanCode(code);
        plan.setFee(BigDecimal.valueOf(10000));
        plan.setPlanDay(3);
        plan.setEnvCount(quota);
        plan.setPlanState("ACTIVE");
        plan.setPlanGroup("PRODUCT");
        return plan;
    }

    private static User seller() {
        User user = new User();
        user.setUserName("seller-1");
        return user;
    }

    private static PaymentPlanUser assignment(String code, PaymentPlan plan, int used) {
        PaymentPlanUser assignment = new PaymentPlanUser();
        assignment.setPlanUserCode(code);
        assignment.setUser(seller());
        assignment.setPlan(plan);
        assignment.setPlanState("ACTIVE");
        assignment.setEnvQuota(plan.getEnvCount());
        assignment.setUsedCount(used);
        assignment.setActiveDate(START);
        assignment.setEndedDate(END);
        return assignment;
    }

    private void clockIsToday() {
        when(coreTimezoneService.getNow()).thenReturn(new java.util.Date(TODAY.getTime()));
    }

    // ------------------------------------------------------------ slot release

    @Test
    void endingALinkReturnsItsSlotToThePlanThatPaidForIt() {
        PaymentPlanUser assignment = assignment("pu-1", plan("p-1", 1), 1);
        when(paymentPlanUserRepository.findByPlanUserCodeForUpdate("pu-1"))
                .thenReturn(Optional.of(assignment));
        when(paymentPlanUserRepository.save(any(PaymentPlanUser.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        service.releaseOne("pu-1");

        assertThat(assignment.getUsedCount()).isZero();
        verify(paymentPlanUserRepository).save(assignment);
    }

    @Test
    void releaseNeverDrivesTheCounterNegative() {
        PaymentPlanUser assignment = assignment("pu-1", plan("p-1", 1), 0);
        when(paymentPlanUserRepository.findByPlanUserCodeForUpdate("pu-1"))
                .thenReturn(Optional.of(assignment));

        service.releaseOne("pu-1");

        assertThat(assignment.getUsedCount()).isZero();
        verify(paymentPlanUserRepository, never()).save(any(PaymentPlanUser.class));
    }

    // ------------------------------------------------- per-assignment verdicts

    @Test
    void exhaustedSelectedPlanSaysClosingALinkFreesTheSlot() {
        clockIsToday();
        when(paymentPlanUserRepository.findByPlanUserCode("pu-1"))
                .thenReturn(Optional.of(assignment("pu-1", plan("p-1", 1), 1)));

        PlanGateModel gate = service.evaluateAssignment("seller-1", "pu-1", "PRODUCT");

        assertThat(gate.isAllowed()).isFalse();
        assertThat(gate.getReason()).isEqualTo(PlanGateModel.REASON_QUOTA_EXHAUSTED);
        assertThat(gate.getMessage()).contains("Close a running link");
    }

    @Test
    void selectedPlanWithRoomIsAllowedAndNamesItselfOnTheGate() {
        clockIsToday();
        PaymentPlanUser assignment = assignment("pu-1", plan("p-1", 2), 1);
        when(paymentPlanUserRepository.findByPlanUserCode("pu-1"))
                .thenReturn(Optional.of(assignment));
        when(paymentPlanUserRepository.findActiveByUserName("seller-1"))
                .thenReturn(List.of(assignment));

        PlanGateModel gate = service.evaluateAssignment("seller-1", "pu-1", "PRODUCT");

        assertThat(gate.isAllowed()).isTrue();
        assertThat(gate.getRemaining()).isEqualTo(1);
        assertThat(gate.getPlanUserCode()).isEqualTo("pu-1");
    }

    @Test
    void anotherAccountsPlanIsNotThisSellersPlan() {
        clockIsToday();
        when(paymentPlanUserRepository.findByPlanUserCode("pu-1"))
                .thenReturn(Optional.of(assignment("pu-1", plan("p-1", 1), 0)));

        PlanGateModel gate = service.evaluateAssignment("someone-else", "pu-1", null);

        assertThat(gate.isAllowed()).isFalse();
        assertThat(gate.getReason()).isEqualTo(PlanGateModel.REASON_NO_PLAN);
    }

    // ---------------------------------------------------- selected-plan spend

    @Test
    void consumeSpendsThePickedPlanNotTheOldestOne() {
        clockIsToday();
        PaymentPlanUser picked = assignment("pu-new", plan("p-new", 1), 0);
        when(paymentPlanUserRepository.findByPlanUserCode("pu-new"))
                .thenReturn(Optional.of(picked));
        when(paymentPlanUserRepository.findByPlanUserCodeForUpdate("pu-new"))
                .thenReturn(Optional.of(picked));
        when(paymentPlanUserRepository.save(any(PaymentPlanUser.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        PlanGateModel gate = service.consumeOne("seller-1", "PRODUCT", "pu-new");

        assertThat(gate.isAllowed()).isTrue();
        assertThat(gate.getPlanUserCode()).isEqualTo("pu-new");
        assertThat(picked.getUsedCount()).isEqualTo(1);
    }

    /**
     * The refusal a seller holding two plans must see when the picked one is
     * full: the spend must not silently move to the other plan, because the
     * screen said this link would be paid for by the picked one.
     */
    @Test
    void exhaustedSelectedPlanIsRefusedEvenWhenAnotherPlanHasRoom() {
        clockIsToday();
        when(paymentPlanUserRepository.findByPlanUserCode("pu-full"))
                .thenReturn(Optional.of(assignment("pu-full", plan("p-full", 1), 1)));

        PlanGateModel gate = service.consumeOne("seller-1", "PRODUCT", "pu-full");

        assertThat(gate.isAllowed()).isFalse();
        assertThat(gate.getReason()).isEqualTo(PlanGateModel.REASON_QUOTA_EXHAUSTED);
        verify(paymentPlanUserRepository, never()).save(any(PaymentPlanUser.class));
    }
}
