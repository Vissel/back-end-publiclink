package com.qrpublic.apartment.domain.buyerplan;

import com.qrpublic.apartment.adapter.template.Result;
import com.qrpublic.apartment.adapter.user.request.AccountListRequest;
import com.qrpublic.apartment.adapter.user.request.CreateAccountOnlyRequest;
import com.qrpublic.apartment.adapter.user.response.AccountDTO;
import com.qrpublic.apartment.adapter.user.response.AccountPageResponse;
import com.qrpublic.apartment.adapter.user.response.CreateAccountOnlyResponse;
import com.qrpublic.apartment.core.model.SellerPlanModel;
import com.qrpublic.apartment.core.model.YogaEnvModel;
import com.qrpublic.apartment.core.service.CorePasswordSetupTokenService;
import com.qrpublic.apartment.core.service.CoreSellerPaymentPlanService;
import com.qrpublic.apartment.core.service.CoreUserService;
import com.qrpublic.apartment.domain.yoga.YogaEnvAccess;
import com.qrpublic.apartment.exception.ApplicationException;
import com.qrpublic.apartment.integration.OperatedUserClient;
import com.qrpublic.apartment.model.SellerDTO;
import com.qrpublic.apartment.service.AccountPasswordStatusService;
import com.qrpublic.apartment.yoga.request.PlanAccountRequest;
import com.qrpublic.apartment.yoga.response.SellerPlanAccountSearchResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The redesigned buyer-plan flow: a first-nonempty four-group search over the
 * authoritative identity service, and a create that either binds an existing
 * account without touching its credentials, or only provisions a new one after
 * an explicitly confirmed empty search.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SellerPaymentPlanDomainAccountSelectionTest {

    @Mock
    private YogaEnvAccess yogaEnvAccess;
    @Mock
    private CoreSellerPaymentPlanService coreSellerPaymentPlanService;
    @Mock
    private CoreUserService coreUserService;
    @Mock
    private OperatedUserClient operatedUserClient;
    @Mock
    private PasswordSetupDomain passwordSetupDomain;
    @Mock
    private AccountPasswordStatusService accountPasswordStatusService;
    @Mock
    private CorePasswordSetupTokenService corePasswordSetupTokenService;
    @InjectMocks
    private SellerPaymentPlanDomain domain;

    @BeforeEach
    void resolveEnvironment() {
        when(yogaEnvAccess.resolveForSeller("token", "seller01"))
                .thenReturn(YogaEnvModel.builder().envId("env-1").sellerUsername("seller01").build());
    }

    private AccountDTO account(String userId, String username, String fullName, boolean active, String... roles) {
        AccountDTO dto = new AccountDTO();
        dto.setUserId(userId);
        dto.setUsername(username);
        dto.setFullName(fullName);
        dto.setActive(active);
        dto.setRoles(List.of(roles));
        dto.setPrimaryRole(roles.length > 0 ? roles[0] : "BUYER");
        return dto;
    }

    private Result<AccountPageResponse> page(int total, AccountDTO... rows) {
        AccountPageResponse body = new AccountPageResponse();
        body.setTotal(total);
        body.setListAccount(List.of(rows));
        return Result.success(body);
    }

    // ------------------------------------------------------------------ search

    @Test
    void typedUsernameIsAlwaysOfferedEvenWhenALookAlikeNameMatchesFirst() {
        // The reported bug: seller types "micro02" (a real account) but a buyer
        // whose FULL NAME is "micro02" used to win the search and hide it, so the
        // plan was bound to micro022. The account named verbatim must come first.
        AccountDTO named = account("u02", "micro02", "Micro Zero Two", true, "SELLER");
        AccountDTO lookAlike = account("u022", "micro022", "micro02", true, "BUYER");
        when(operatedUserClient.listAccounts(any())).thenAnswer(inv -> {
            AccountListRequest req = inv.getArgument(0);
            if (req.getUsernames() != null && !req.getUsernames().isEmpty()) {
                return Mono.just(page(1, named));
            }
            if ("SELLER".equals(req.getRole()) && req.getUsername() != null) {
                return Mono.just(page(1, named)); // same row again: must not duplicate
            }
            if ("BUYER".equals(req.getRole()) && req.getName() != null) {
                return Mono.just(page(1, lookAlike));
            }
            return Mono.just(page(0));
        });

        SellerPlanAccountSearchResponse result = domain.searchAccounts("token", "seller01", "micro02", 0, 20);

        assertThat(result.getAccounts()).extracting("username").containsExactly("micro02", "micro022");
        assertThat(result.getMatchGroup()).isEqualTo(SellerPlanAccountSearchResponse.GROUP_SELLER_USERNAME);
        assertThat(result.getTotal()).isEqualTo(2);
    }

    @Test
    void searchReturnsNoneOnlyAfterEverySourceComesBackEmpty() {
        when(operatedUserClient.listAccounts(any())).thenReturn(Mono.just(page(0)));

        SellerPlanAccountSearchResponse result = domain.searchAccounts("token", "seller01", "Ghost", 0, 20);

        assertThat(result.getMatchGroup()).isEqualTo(SellerPlanAccountSearchResponse.GROUP_NONE);
        assertThat(result.getAccounts()).isEmpty();
        // exact username + buyer/seller username + buyer/seller name
        verify(operatedUserClient, times(5)).listAccounts(any());
    }

    @Test
    void aSearchOutageIsAnErrorNotAnEmptyResult() {
        when(operatedUserClient.listAccounts(any())).thenReturn(Mono.error(new RuntimeException("down")));

        assertThatThrownBy(() -> domain.searchAccounts("token", "seller01", "Nguyen", 0, 20))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode").isEqualTo(502);
    }

    // -------------------------------------------------------------- EXISTING

    private void stubExactResolve(AccountDTO identity) {
        when(operatedUserClient.listAccounts(any())).thenAnswer(inv -> {
            AccountListRequest req = inv.getArgument(0);
            if (req.getUsernames() != null && !req.getUsernames().isEmpty()) {
                return Mono.just(page(1, identity));
            }
            return Mono.just(page(0));
        });
    }

    @Test
    void existingAccountIsBoundWithoutAnyCredentialOrSetupProvisioning() {
        stubExactResolve(account("u1", "nguyen.a", "Nguyen A", true, "BUYER"));
        when(coreUserService.findUserEntityByUsername("nguyen.a"))
                .thenReturn(Optional.of(new com.qrpublic.apartment.entity.User()));
        when(coreSellerPaymentPlanService.createPlan(eq("env-1"), eq("seller01"), anyString(), eq("nguyen.a"),
                any(), anyInt(), any(), anyString()))
                .thenReturn(SellerPlanModel.builder().sellerPlanCode("p1").envId("env-1").buyerUsername("nguyen.a")
                        .build());
        when(accountPasswordStatusService.isPasswordSet("nguyen.a")).thenReturn(true);

        PlanAccountRequest acc = new PlanAccountRequest();
        acc.setMode("EXISTING");
        acc.setUserId("u1");
        acc.setUsername("nguyen.a");

        SellerPlanModel plan = domain.createPlan("token", "seller01", acc, "mail@x.com", 5,
                new BigDecimal("100000"), "DAYS");

        assertThat(plan.getBuyerUsername()).isEqualTo("nguyen.a");
        assertThat(plan.isPasswordSet()).isTrue();
        verify(operatedUserClient, never()).createAccountOnly(any());
        verify(passwordSetupDomain, never()).issueAndNotify(any(), any(), any(), any(), any(), any());
    }

    @Test
    void existingAccountMissingItsLocalBusinessRowGetsOneCreatedWithItsRealRole() {
        stubExactResolve(account("u9", "seller.x", "Seller X", true, "SELLER"));
        when(coreUserService.findUserEntityByUsername("seller.x")).thenReturn(Optional.empty());
        when(coreSellerPaymentPlanService.createPlan(any(), any(), any(), any(), any(), anyInt(), any(), any()))
                .thenReturn(SellerPlanModel.builder().sellerPlanCode("p2").buyerUsername("seller.x").build());
        when(accountPasswordStatusService.isPasswordSet("seller.x")).thenReturn(true);

        PlanAccountRequest acc = new PlanAccountRequest();
        acc.setMode("EXISTING");
        acc.setUserId("u9");
        acc.setUsername("seller.x");

        domain.createPlan("token", "seller01", acc, null, 5, new BigDecimal("1"), "DAYS");

        verify(coreUserService).createNewUser(org.mockito.ArgumentMatchers.argThat(
                (SellerDTO dto) -> "SELLER".equals(dto.getUserType().name())));
    }

    @Test
    void aStaleExistingSelectionIsRejectedBeforeAnyWrite() {
        when(operatedUserClient.listAccounts(any())).thenReturn(Mono.just(page(0)));

        PlanAccountRequest acc = new PlanAccountRequest();
        acc.setMode("EXISTING");
        acc.setUserId("gone");
        acc.setUsername("gone.user");

        assertThatThrownBy(() -> domain.createPlan("token", "seller01", acc, null, 5, new BigDecimal("1"), "DAYS"))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode").isEqualTo(409);
        verify(coreSellerPaymentPlanService, never()).createPlan(any(), any(), any(), any(), any(), anyInt(), any(),
                any());
    }

    // ------------------------------------------------------------------- NEW

    @Test
    void confirmedEmptySearchProvisionsANewAccountAndIssuesTheLink() {
        // all four search groups empty (both the picker recheck and none resolve)
        when(operatedUserClient.listAccounts(any())).thenReturn(Mono.just(page(0)));
        CreateAccountOnlyResponse created = new CreateAccountOnlyResponse();
        created.setUserId("new-1");
        created.setUserName("ghost");
        created.setFullName("Ghost");
        when(operatedUserClient.createAccountOnly(any())).thenReturn(Mono.just(Result.success(created)));
        when(coreUserService.findUserEntityByUsername("ghost")).thenReturn(Optional.empty());
        when(coreSellerPaymentPlanService.createPlan(any(), any(), any(), any(), any(), anyInt(), any(), any()))
                .thenReturn(SellerPlanModel.builder().sellerPlanCode("p3").buyerUsername("ghost").build());
        when(passwordSetupDomain.issueAndNotify(any(), any(), any(), any(), any(), any()))
                .thenReturn(PasswordSetupDomain.IssuedLink.builder().absoluteLink("https://x/link").build());

        PlanAccountRequest acc = new PlanAccountRequest();
        acc.setMode("NEW");
        acc.setFullName("Ghost");

        SellerPlanModel plan = domain.createPlan("token", "seller01", acc, null, 3, new BigDecimal("9"), "DAYS");

        assertThat(plan.getSetupLink()).isEqualTo("https://x/link");
        assertThat(plan.isPasswordSet()).isFalse();
        verify(operatedUserClient).createAccountOnly(any(CreateAccountOnlyRequest.class));
        verify(coreUserService).createNewUser(any(SellerDTO.class));
    }

    @Test
    void newCreationIsRefusedWhenAnAccountAppearedSinceConfirmation() {
        // the recheck finds a match in the first group
        when(operatedUserClient.listAccounts(any())).thenAnswer(inv -> {
            AccountListRequest req = inv.getArgument(0);
            if ("BUYER".equals(req.getRole()) && req.getName() != null) {
                return Mono.just(page(1, account("u1", "ghost", "Ghost", true, "BUYER")));
            }
            return Mono.just(page(0));
        });

        PlanAccountRequest acc = new PlanAccountRequest();
        acc.setMode("NEW");
        acc.setFullName("Ghost");

        assertThatThrownBy(() -> domain.createPlan("token", "seller01", acc, null, 3, new BigDecimal("9"), "DAYS"))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode").isEqualTo(409);
        verify(operatedUserClient, never()).createAccountOnly(any());
    }

    @Test
    void newCreationIsRefusedWhenTheTypedNameIsAnExistingUsername() {
        // "micro02" typed into an empty-looking picker is an existing account:
        // minting "micro022" for it (slug + 2) bound the plan to a stranger and
        // left the real owner paying by transfer for every booking.
        when(operatedUserClient.listAccounts(any())).thenAnswer(inv -> {
            AccountListRequest req = inv.getArgument(0);
            if (req.getUsernames() != null && !req.getUsernames().isEmpty()) {
                return Mono.just(page(1, account("u02", "micro02", "Micro Zero Two", true, "SELLER")));
            }
            return Mono.just(page(0));
        });

        PlanAccountRequest acc = new PlanAccountRequest();
        acc.setMode("NEW");
        acc.setFullName("micro02");

        assertThatThrownBy(() -> domain.createPlan("token", "seller01", acc, null, 3, new BigDecimal("9"), "DAYS"))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode").isEqualTo(409);
        verify(operatedUserClient, never()).createAccountOnly(any());
    }

    @Test
    void aMissingAccountDiscriminatorIsARefusalNeverAnImplicitCreate() {
        assertThatThrownBy(() -> domain.createPlan("token", "seller01", null, null, 3, new BigDecimal("9"), "DAYS"))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode").isEqualTo(400);
        verify(operatedUserClient, never()).createAccountOnly(any());
    }
}
