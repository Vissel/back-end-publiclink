package com.qrpublic.apartment.domain.buyerplan;

import com.qrpublic.apartment.core.model.SellerPlanModel;
import com.qrpublic.apartment.core.model.YogaEnvModel;
import com.qrpublic.apartment.core.service.CoreSellerPaymentPlanService;
import com.qrpublic.apartment.core.service.CoreUserService;
import com.qrpublic.apartment.domain.yoga.YogaEnvAccess;
import com.qrpublic.apartment.exception.ApplicationException;
import com.qrpublic.apartment.service.AccountPasswordStatusService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Regression for the seller's "Gói thanh toán Yoga" password column: the local
 * authentication_method can be stale for an account that already chose a
 * password, so the list must use the account service's answer for every buyer.
 */
@ExtendWith(MockitoExtension.class)
class SellerPaymentPlanDomainPasswordStatusTest {

    @Mock
    private YogaEnvAccess yogaEnvAccess;
    @Mock
    private CoreSellerPaymentPlanService coreSellerPaymentPlanService;
    @Mock
    private CoreUserService coreUserService;
    @Mock
    private AccountPasswordStatusService accountPasswordStatusService;
    @InjectMocks
    private SellerPaymentPlanDomain domain;

    private SellerPlanModel plan(String username) {
        return SellerPlanModel.builder()
                .sellerPlanCode("plan-" + username)
                .envId("env-1")
                .buyerUsername(username)
                .build();
    }

    private void resolveEnvironment() {
        when(yogaEnvAccess.resolveForSeller("token", "seller01"))
                .thenReturn(YogaEnvModel.builder().envId("env-1").sellerUsername("seller01").build());
    }

    @Test
    void anExistingBuyerWithARealPasswordShowsSetEvenWhenTheLocalCacheIsStale() {
        resolveEnvironment();
        SellerPlanModel existing = plan("X-964211");
        when(coreSellerPaymentPlanService.findPlansByEnv("env-1")).thenReturn(List.of(existing));
        when(accountPasswordStatusService.isPasswordSet("X-964211")).thenReturn(true);
        // The local row may still say UNAUTHENTICATED; it is deliberately not
        // consulted, so a stale cache cannot override the account service.

        List<SellerPlanModel> result = domain.listPlans("token", "seller01");

        assertThat(result).hasSize(1);
        assertThat(result.get(0).isPasswordSet()).isTrue();
        verify(coreUserService, never()).findByUsername("X-964211");
    }

    @Test
    void aNewBuyerStillBehindTheSetupLinkShowsNotSet() {
        resolveEnvironment();
        SellerPlanModel fresh = plan("new.buyer");
        when(coreSellerPaymentPlanService.findPlansByEnv("env-1")).thenReturn(List.of(fresh));
        when(accountPasswordStatusService.isPasswordSet("new.buyer")).thenReturn(false);

        List<SellerPlanModel> result = domain.listPlans("token", "seller01");

        assertThat(result.get(0).isPasswordSet()).isFalse();
    }

    @Test
    void eachBuyerGetsTheirOwnAccountServiceAnswer() {
        resolveEnvironment();
        SellerPlanModel first = plan("first.buyer");
        SellerPlanModel second = plan("second.buyer");
        when(coreSellerPaymentPlanService.findPlansByEnv("env-1")).thenReturn(List.of(first, second));
        when(accountPasswordStatusService.isPasswordSet("first.buyer")).thenReturn(true);
        when(accountPasswordStatusService.isPasswordSet("second.buyer")).thenReturn(false);

        List<SellerPlanModel> result = domain.listPlans("token", "seller01");

        assertThat(result.get(0).isPasswordSet()).isTrue();
        assertThat(result.get(1).isPasswordSet()).isFalse();
    }

    @Test
    void anAccountServiceOutageFailsTheListInsteadOfMislabelingEveryBuyer() {
        resolveEnvironment();
        when(coreSellerPaymentPlanService.findPlansByEnv("env-1")).thenReturn(List.of(plan("X-964211")));
        when(accountPasswordStatusService.isPasswordSet("X-964211"))
                .thenThrow(new ApplicationException("Could not reach the account service.", 502));

        assertThatThrownBy(() -> domain.listPlans("token", "seller01"))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode").isEqualTo(502);
    }
}
