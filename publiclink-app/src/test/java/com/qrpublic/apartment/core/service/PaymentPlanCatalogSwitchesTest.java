package com.qrpublic.apartment.core.service;

import com.qrpublic.apartment.core.model.PaymentPlanModel;
import com.qrpublic.apartment.entity.PaymentPlan;
import com.qrpublic.apartment.exception.ResourceNotFoundException;
import com.qrpublic.apartment.exception.ValidationException;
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
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The two admin switches of the plan catalog. Activation is the functional one:
 * only an ACTIVE entry may be used, so a deactivated plan must stop being
 * assignable. Visibility is a display one: a hidden entry leaves the listings
 * while the unfiltered catalog keeps serving purchase validation, so an order
 * already in flight still completes.
 */
@ExtendWith(MockitoExtension.class)
class PaymentPlanCatalogSwitchesTest {

    private static final Timestamp NOW = Timestamp.valueOf(LocalDateTime.of(2026, 12, 5, 0, 0));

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

    @Test
    void deactivatedPlanCannotBeAssignedToASeller() {
        PaymentPlan plan = plan("P1", "INACTIVE", false);
        when(paymentPlanRepository.findByPlanCode("P1")).thenReturn(Optional.of(plan));

        assertThatThrownBy(() -> service.createAssignment("seller-1", "P1"))
                .isInstanceOf(ValidationException.class)
                .hasMessageContaining("Only an active payment plan");

        verify(paymentPlanUserRepository, never()).save(any());
    }

    @Test
    void activePlanIsStillAssigned() {
        PaymentPlan plan = plan("P1", "ACTIVE", false);
        com.qrpublic.apartment.entity.User seller = new com.qrpublic.apartment.entity.User();
        seller.setUserName("seller-1");
        when(paymentPlanRepository.findByPlanCode("P1")).thenReturn(Optional.of(plan));
        when(coreUserService.getUserEntityByUsername("seller-1")).thenReturn(seller);
        when(paymentPlanUserRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        var assignment = service.createAssignment("seller-1", "P1");

        assertThat(assignment.getPlanUserCode()).isNotBlank();
        assertThat(assignment.getEnvQuota()).isEqualTo(1);
        assertThat(assignment.getPlanState()).isEqualTo("CREATE");
    }

    @Test
    void planStateSwitchStoresTheNewValue() {
        PaymentPlan plan = plan("P1", "ACTIVE", false);
        when(paymentPlanRepository.findByPlanCode("P1")).thenReturn(Optional.of(plan));
        when(paymentPlanRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(coreTimezoneService.getNow()).thenReturn(NOW);

        PaymentPlanModel updated = service.setPlanState("P1", "inactive");

        assertThat(updated.getPlanState()).isEqualTo("INACTIVE");
        assertThat(plan.isHidden()).isFalse();
    }

    @Test
    void unknownPlanStateIsRefused() {
        assertThatThrownBy(() -> service.setPlanState("P1", "PAUSED"))
                .isInstanceOf(ValidationException.class);

        verify(paymentPlanRepository, never()).save(any());
    }

    @Test
    void unknownPlanCodeIsNotFound() {
        when(paymentPlanRepository.findByPlanCode("ghost")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.setPlanHidden("ghost", true))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void hiddenPlanLeavesTheVisibleCatalogButStaysPurchasable() {
        PaymentPlan hidden = plan("P1", "ACTIVE", true);
        PaymentPlan shown = plan("P2", "ACTIVE", false);
        when(paymentPlanRepository.findAllActiveVisible()).thenReturn(List.of(shown));
        when(paymentPlanRepository.findAllActive()).thenReturn(List.of(hidden, shown));
        when(paymentPlanRepository.findAllByOrderByFeeAscPlanDayAsc()).thenReturn(List.of(hidden, shown));

        assertThat(service.findActiveVisiblePlans()).extracting(PaymentPlanModel::getPlanCode).containsExactly("P2");
        assertThat(service.findActivePlans()).extracting(PaymentPlanModel::getPlanCode).containsExactly("P1", "P2");
        assertThat(service.findAllPlans()).hasSize(2);
        assertThat(service.findActiveVisiblePlans().get(0).isHidden()).isFalse();
    }

    private static PaymentPlan plan(String code, String state, boolean hidden) {
        PaymentPlan plan = new PaymentPlan();
        plan.setPlanCode(code);
        plan.setFee(BigDecimal.valueOf(30000));
        plan.setPlanDay(7);
        plan.setEnvCount(1);
        plan.setPlanState(state);
        plan.setPlanGroup("PRODUCT");
        plan.setHidden(hidden);
        return plan;
    }
}
