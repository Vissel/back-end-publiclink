package com.qrpublic.apartment.core.service;

import com.qrpublic.apartment.entity.SaleEnvironment;
import com.qrpublic.apartment.repository.SaleEnvironmentRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.Optional;

import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The single place a link stops being live - seller closes the sale, scheduler
 * expires it - is also the single place the plan slot comes back. The update
 * only matches a still-running row, so the two paths can never release twice.
 */
@ExtendWith(MockitoExtension.class)
class CoreSaleEnvironmentReleaseTest {

    private static final Timestamp NOW = Timestamp.valueOf(LocalDate.now().atStartOfDay());

    @Mock
    private SaleEnvironmentRepository saleEnvironmentRepository;
    @Mock
    private CorePaymentPlanService corePaymentPlanService;
    @InjectMocks
    private CoreSaleEnvironmentService service;

    private static SaleEnvironment env(String planUserCode) {
        SaleEnvironment env = new SaleEnvironment();
        env.setEnvId("env-1");
        env.setPlanUserCode(planUserCode);
        return env;
    }

    @Test
    void closingALiveLinkReturnsItsSlot() {
        when(saleEnvironmentRepository.findById("env-1")).thenReturn(Optional.of(env("pu-1")));
        when(saleEnvironmentRepository.expireEnvironment("env-1", NOW)).thenReturn(1);

        service.expireEnvironment("env-1", NOW);

        verify(corePaymentPlanService).releaseOne("pu-1");
    }

    @Test
    void alreadyClosedLinkReleasesNothing() {
        when(saleEnvironmentRepository.findById("env-1")).thenReturn(Optional.of(env("pu-1")));
        // The conditional update matched nothing: the row was already closed,
        // so its slot was returned by whoever closed it first.
        when(saleEnvironmentRepository.expireEnvironment("env-1", NOW)).thenReturn(0);

        service.expireEnvironment("env-1", NOW);

        verify(corePaymentPlanService, never()).releaseOne(org.mockito.ArgumentMatchers.anyString());
    }

    @Test
    void legacyLinkWithoutAPlanStampReleasesNothing() {
        when(saleEnvironmentRepository.findById("env-1")).thenReturn(Optional.of(env(null)));
        when(saleEnvironmentRepository.expireEnvironment("env-1", NOW)).thenReturn(1);

        service.expireEnvironment("env-1", NOW);

        verify(corePaymentPlanService, never()).releaseOne(org.mockito.ArgumentMatchers.anyString());
    }
}
