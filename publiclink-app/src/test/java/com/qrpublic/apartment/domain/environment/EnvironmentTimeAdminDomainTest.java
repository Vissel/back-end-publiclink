package com.qrpublic.apartment.domain.environment;

import com.qrpublic.apartment.core.linkBuilder.LinkSlugService;
import com.qrpublic.apartment.core.model.LinkModel;
import com.qrpublic.apartment.core.model.PlanGateModel;
import com.qrpublic.apartment.core.service.CorePaymentPlanService;
import com.qrpublic.apartment.core.service.CoreSaleEnvironmentService;
import com.qrpublic.apartment.core.service.CoreTimezoneService;
import com.qrpublic.apartment.core.service.CoreUserService;
import com.qrpublic.apartment.entity.Request;
import com.qrpublic.apartment.entity.SaleEnvironment;
import com.qrpublic.apartment.exception.ApplicationException;
import com.qrpublic.apartment.repository.SaleEnvironmentRepository;
import com.qrpublic.apartment.service.LinkService;
import com.qrpublic.apartment.saleenv.request.ActivateEnvironmentRequest;
import com.qrpublic.apartment.saleenv.request.DeactivateEnvironmentRequest;
import com.qrpublic.apartment.saleenv.request.ExtendEnvironmentRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Admin control of an environment's live window. The rules these tests pin:
 * a link is always charged to a plan, the new closing time never passes that
 * plan's payment deadline (and the plan itself is never written), a link keeps
 * the slot it already holds instead of being refused by its own quota, and
 * reactivation clears the scheduler's closing stamp.
 */
@ExtendWith(MockitoExtension.class)
class EnvironmentTimeAdminDomainTest {

    private static final String OWNER = "seller-1";
    private static final String REQ_UUID = "request-1";
    private static final String PLAN = "plan-1";
    private static final Timestamp NOW = Timestamp.valueOf(LocalDateTime.of(2026, 12, 5, 0, 0));
    private static final Timestamp TWO_DAYS_LATER = Timestamp.valueOf(LocalDateTime.of(2026, 12, 7, 0, 0));
    private static final Timestamp TEN_DAYS_LATER = Timestamp.valueOf(LocalDateTime.of(2026, 12, 15, 0, 0));

    @Mock
    private SaleEnvironmentRepository saleEnvironmentRepository;
    @Mock
    private CoreSaleEnvironmentService coreSaleEnvironmentService;
    @Mock
    private CorePaymentPlanService corePaymentPlanService;
    @Mock
    private CoreTimezoneService coreTimezoneService;
    @Mock
    private LinkService linkService;
    @Mock
    private LinkSlugService linkSlugService;
    @Mock
    private CoreUserService coreUserService;

    @InjectMocks
    private EnvironmentTimeAdminDomain domain;

    // ------------------------------------------------------------------ activate

    @Test
    void activateRefusesALinkThatIsStillRunning() {
        SaleEnvironment env = environment(true, TWO_DAYS_LATER, null);
        stubFind(env);

        assertThatThrownBy(() -> domain.activate(activate(NOW.getTime(), 5)))
                .isInstanceOf(ApplicationException.class)
                .satisfies(error -> assertThat(((ApplicationException) error).getErrorCode()).isEqualTo(400));

        verify(corePaymentPlanService, never()).consumeOne(any(), any(), any());
        verify(saleEnvironmentRepository, never()).saveAndFlush(any());
    }

    @Test
    void activateOpensTheWindowForTheChosenHoursAndClearsTheClosingStamp() {
        SaleEnvironment env = environment(false, TWO_DAYS_LATER, null);
        env.setEndedAt(NOW);
        stubFind(env);
        when(corePaymentPlanService.evaluateAssignment(OWNER, PLAN, null)).thenReturn(allowed());
        when(corePaymentPlanService.findAssignmentDeadline(PLAN)).thenReturn(TEN_DAYS_LATER);
        when(linkService.generateSecureUrlUntil(eq(REQ_UUID), anyMap(), any(Timestamp.class)))
                .thenReturn(new LinkModel("new-token", NOW, TEN_DAYS_LATER));
        when(linkSlugService.mintSlug(OWNER, null)).thenReturn("seller-1-short-link");

        var dto = domain.activate(activate(NOW.getTime(), 5));

        assertThat(env.isState()).isTrue();
        assertThat(env.getWillStartedAt()).isEqualTo(NOW);
        assertThat(env.getWillEndedAt()).isEqualTo(Timestamp.valueOf(NOW.toLocalDateTime().plusHours(5)));
        assertThat(env.getEndedAt()).isNull();
        assertThat(env.getPlanUserCode()).isEqualTo(PLAN);
        assertThat(env.getPublicLink()).isEqualTo("new-token");
        // The shared slug is minted once, on first activation.
        assertThat(env.getSlug()).isEqualTo("seller-1-short-link");
        assertThat(dto.isEnvStatus()).isTrue();
        verify(corePaymentPlanService).consumeOne(OWNER, null, PLAN);
        verify(coreSaleEnvironmentService).clearEndedAt("env-1");
    }

    @Test
    void activateRefusesAnEndPastThePlanDeadlineAndSpendsNothing() {
        SaleEnvironment env = environment(false, TWO_DAYS_LATER, null);
        stubFind(env);
        when(corePaymentPlanService.evaluateAssignment(OWNER, PLAN, null)).thenReturn(allowed());
        when(corePaymentPlanService.findAssignmentDeadline(PLAN)).thenReturn(TWO_DAYS_LATER);

        assertThatThrownBy(() -> domain.activate(activate(NOW.getTime(), 400)))
                .isInstanceOf(ApplicationException.class)
                .hasMessageContaining("payment deadline");

        verify(corePaymentPlanService, never()).consumeOne(any(), any(), any());
        verify(saleEnvironmentRepository, never()).saveAndFlush(any());
    }

    @Test
    void activateRefusesAPlanThatIsNotUsableAndKeepsTheLinkClosed() {
        SaleEnvironment env = environment(false, TWO_DAYS_LATER, null);
        stubFind(env);
        when(corePaymentPlanService.evaluateAssignment(OWNER, PLAN, null))
                .thenReturn(blocked(PlanGateModel.REASON_EXPIRED));

        assertThatThrownBy(() -> domain.activate(activate(NOW.getTime(), 5)))
                .isInstanceOf(ApplicationException.class)
                .satisfies(error -> assertThat(((ApplicationException) error).getErrorCode()).isEqualTo(403));

        verify(saleEnvironmentRepository, never()).saveAndFlush(any());
    }

    @Test
    void activationSpendsOneSlotAndNeverReleasesTheClosedLinksOldOne() {
        SaleEnvironment env = environment(false, TWO_DAYS_LATER, "old-plan");
        env.setEndedAt(NOW);
        stubFind(env);
        when(corePaymentPlanService.evaluateAssignment(OWNER, PLAN, null)).thenReturn(allowed());
        when(corePaymentPlanService.findAssignmentDeadline(PLAN)).thenReturn(TEN_DAYS_LATER);
        when(linkService.generateSecureUrlUntil(eq(REQ_UUID), anyMap(), any(Timestamp.class)))
                .thenReturn(new LinkModel("new-token", NOW, TEN_DAYS_LATER));

        domain.activate(activate(NOW.getTime(), 3));

        // The expire path already returned the slot when the link closed; a second
        // release here would inflate the plan's quota.
        verify(corePaymentPlanService, never()).releaseOne(any());
        verify(corePaymentPlanService).consumeOne(OWNER, null, PLAN);
    }

    // ---------------------------------------------------------------- deactivate

    @Test
    void deactivateWithoutAFutureInstantClosesTheLinkAndFreesTheSlot() {
        SaleEnvironment env = environment(true, TWO_DAYS_LATER, PLAN);
        stubFind(env);
        DeactivateEnvironmentRequest request = new DeactivateEnvironmentRequest();
        request.setRequestUuid(REQ_UUID);

        var dto = domain.deactivate(request);

        verify(coreSaleEnvironmentService).expireEnvironment("env-1", NOW);
        assertThat(dto.isEnvStatus()).isFalse();
    }

    @Test
    void deactivateWithAFutureInstantOnlyMovesThePlannedEnd() {
        SaleEnvironment env = environment(true, TWO_DAYS_LATER, PLAN);
        stubFind(env);
        Timestamp later = Timestamp.valueOf(LocalDateTime.of(2026, 12, 6, 0, 0));
        DeactivateEnvironmentRequest request = new DeactivateEnvironmentRequest();
        request.setRequestUuid(REQ_UUID);
        request.setEndAt(later.getTime());

        domain.deactivate(request);

        assertThat(env.getWillEndedAt()).isEqualTo(later);
        assertThat(env.isState()).isTrue();
        verify(coreSaleEnvironmentService, never()).expireEnvironment(any(), any());
    }

    @Test
    void deactivateRefusesAnAlreadyInactiveLink() {
        SaleEnvironment env = environment(false, TWO_DAYS_LATER, PLAN);
        stubFind(env);
        DeactivateEnvironmentRequest request = new DeactivateEnvironmentRequest();
        request.setRequestUuid(REQ_UUID);

        assertThatThrownBy(() -> domain.deactivate(request))
                .isInstanceOf(ApplicationException.class);

        verify(coreSaleEnvironmentService, never()).expireEnvironment(any(), any());
    }

    // -------------------------------------------------------------------- extend

    @Test
    void extendRefusesAClosedSale() {
        SaleEnvironment env = environment(false, TWO_DAYS_LATER, PLAN);
        stubFind(env);
        ExtendEnvironmentRequest request = new ExtendEnvironmentRequest();
        request.setRequestUuid(REQ_UUID);
        request.setDurationHours(24);

        assertThatThrownBy(() -> domain.extend(request))
                .isInstanceOf(ApplicationException.class)
                .hasMessageContaining("closed");
    }

    @Test
    void extendAddsHoursToTheCurrentEndAndRemintsTheLink() {
        SaleEnvironment env = environment(true, TWO_DAYS_LATER, PLAN);
        stubFind(env);
        when(corePaymentPlanService.evaluateAssignment(OWNER, PLAN, null)).thenReturn(allowed());
        when(corePaymentPlanService.findAssignmentDeadline(PLAN)).thenReturn(TEN_DAYS_LATER);
        when(linkService.generateSecureUrlUntil(eq(REQ_UUID), anyMap(), any(Timestamp.class)))
                .thenReturn(new LinkModel("new-token", NOW, TEN_DAYS_LATER));
        ExtendEnvironmentRequest request = new ExtendEnvironmentRequest();
        request.setRequestUuid(REQ_UUID);
        request.setDurationHours(12);

        domain.extend(request);

        assertThat(env.getWillEndedAt()).isEqualTo(Timestamp.valueOf(LocalDateTime.of(2026, 12, 7, 12, 0)));
        assertThat(env.getPublicLink()).isEqualTo("new-token");
        verify(corePaymentPlanService, never()).consumeOne(any(), any(), any());
        verify(corePaymentPlanService, never()).releaseOne(any());
    }

    @Test
    void extendRefusesAnEndPastThePaymentDeadline() {
        SaleEnvironment env = environment(true, TWO_DAYS_LATER, PLAN);
        stubFind(env);
        when(corePaymentPlanService.evaluateAssignment(OWNER, PLAN, null)).thenReturn(allowed());
        when(corePaymentPlanService.findAssignmentDeadline(PLAN)).thenReturn(TEN_DAYS_LATER);
        ExtendEnvironmentRequest request = new ExtendEnvironmentRequest();
        request.setRequestUuid(REQ_UUID);
        request.setEndAt(Timestamp.valueOf(LocalDateTime.of(2026, 12, 20, 0, 0)).getTime());

        assertThatThrownBy(() -> domain.extend(request))
                .isInstanceOf(ApplicationException.class)
                .hasMessageContaining("payment deadline");

        verify(saleEnvironmentRepository, never()).save(any());
    }

    @Test
    void extendKeepsTheSlotTheLinkAlreadyHoldsWhenThePlansQuotaIsFull() {
        SaleEnvironment env = environment(true, TWO_DAYS_LATER, PLAN);
        stubFind(env);
        when(corePaymentPlanService.evaluateAssignment(OWNER, PLAN, null))
                .thenReturn(blocked(PlanGateModel.REASON_QUOTA_EXHAUSTED));
        when(corePaymentPlanService.findAssignmentDeadline(PLAN)).thenReturn(TEN_DAYS_LATER);
        when(linkService.generateSecureUrlUntil(eq(REQ_UUID), anyMap(), any(Timestamp.class)))
                .thenReturn(new LinkModel("new-token", NOW, TEN_DAYS_LATER));
        ExtendEnvironmentRequest request = new ExtendEnvironmentRequest();
        request.setRequestUuid(REQ_UUID);
        request.setDurationHours(6);

        domain.extend(request);

        verify(corePaymentPlanService, never()).consumeOne(any(), any(), any());
        assertThat(env.getWillEndedAt()).isEqualTo(Timestamp.valueOf(LocalDateTime.of(2026, 12, 7, 6, 0)));
    }

    @Test
    void extendMovesTheLinkToThePlanTheAdminSelected() {
        SaleEnvironment env = environment(true, TWO_DAYS_LATER, "old-plan");
        stubFind(env);
        when(corePaymentPlanService.evaluateAssignment(OWNER, PLAN, null)).thenReturn(allowed());
        when(corePaymentPlanService.findAssignmentDeadline(PLAN)).thenReturn(TEN_DAYS_LATER);
        when(linkService.generateSecureUrlUntil(eq(REQ_UUID), anyMap(), any(Timestamp.class)))
                .thenReturn(new LinkModel("new-token", NOW, TEN_DAYS_LATER));
        ExtendEnvironmentRequest request = new ExtendEnvironmentRequest();
        request.setRequestUuid(REQ_UUID);
        request.setPlanUserCode(PLAN);
        request.setDurationHours(6);

        domain.extend(request);

        verify(corePaymentPlanService).releaseOne("old-plan");
        verify(corePaymentPlanService).consumeOne(OWNER, null, PLAN);
        assertThat(env.getPlanUserCode()).isEqualTo(PLAN);
    }

    @Test
    void extendWithoutAnyPlanLinkIsRefusedWithAReason() {
        SaleEnvironment env = environment(true, TWO_DAYS_LATER, null);
        stubFind(env);
        ExtendEnvironmentRequest request = new ExtendEnvironmentRequest();
        request.setRequestUuid(REQ_UUID);
        request.setDurationHours(6);

        assertThatThrownBy(() -> domain.extend(request))
                .isInstanceOf(ApplicationException.class)
                .hasMessageContaining("payment plan");
    }

    // ------------------------------------------------------------------ fixtures

    private void stubFind(SaleEnvironment env) {
        when(coreTimezoneService.getNow()).thenReturn(NOW);
        when(saleEnvironmentRepository.findByRequestReqUuid(REQ_UUID)).thenReturn(Optional.of(env));
    }

    private static ActivateEnvironmentRequest activate(Long startAt, int hours) {
        ActivateEnvironmentRequest request = new ActivateEnvironmentRequest();
        request.setRequestUuid(REQ_UUID);
        request.setPlanUserCode(PLAN);
        request.setStartAt(startAt);
        request.setDurationHours(hours);
        return request;
    }

    private static SaleEnvironment environment(boolean running, Timestamp willEndedAt, String planCode) {
        Request request = new Request();
        request.setReqUUID(REQ_UUID);
        request.setSellerName(OWNER);
        request.setProducts(new ArrayList<>());
        SaleEnvironment env = new SaleEnvironment(request);
        env.setEnvId("env-1");
        env.setState(running);
        env.setWillStartedAt(NOW);
        env.setWillEndedAt(willEndedAt);
        env.setPlanUserCode(planCode);
        env.setPublicLink("old-token");
        return env;
    }

    private static PlanGateModel allowed() {
        return PlanGateModel.builder()
                .allowed(true)
                .reason(PlanGateModel.REASON_OK)
                .planUserCode(PLAN)
                .remaining(1)
                .deadline(TEN_DAYS_LATER)
                .build();
    }

    private static PlanGateModel blocked(String reason) {
        return PlanGateModel.builder()
                .allowed(false)
                .reason(reason)
                .message("The selected plan cannot be used right now.")
                .remaining(0)
                .build();
    }
}
