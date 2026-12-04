package com.qrpublic.apartment.domain.user;

import com.qrpublic.apartment.adapter.user.response.AccountDTO;
import com.qrpublic.apartment.adapter.user.response.AccountPageResponse;
import com.qrpublic.apartment.adapter.user.response.AccountRemoveResponse;
import com.qrpublic.apartment.core.service.CoreUserService;
import com.qrpublic.apartment.entity.User;
import com.qrpublic.apartment.exception.ApplicationException;
import com.qrpublic.apartment.integration.OperatedUserClient;
import com.qrpublic.apartment.repository.UserRepository;
import com.qrpublic.apartment.requestmodel.Pagination;
import com.qrpublic.apartment.service.CallerRoleService;
import com.qrpublic.apartment.user.request.AdminAccountListRequest;
import com.qrpublic.apartment.user.response.AdminAccountListResponse;
import com.qrpublic.apartment.user.response.AdminAccountResponse;
import com.qrpublic.apartment.adapter.template.Result;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The workspace half of user management: what the account service answers,
 * joined
 * with what only this database knows, without ever pretending the two are one.
 *
 * <p>
 * Three behaviours are worth pinning down. An account that is SELLER and WRITER
 * must
 * arrive with BOTH, because showing one is how an admin ends up revoking the
 * wrong
 * thing. An email filter must be resolved here - the identity table has no
 * email - and
 * must short-circuit rather than degrade into "no filter". And a refusal from
 * the
 * account service must reach the admin with its reason, since "you are the last
 * active
 * administrator" is the only actionable text in that flow.
 */
@ExtendWith(MockitoExtension.class)
class AccountManageDomainTest {

    private static final String ADMIN = "thachnnn";

    @Mock
    private OperatedUserClient operatedUserClient;
    @Mock
    private UserRepository userRepository;
    @Mock
    private CoreUserService coreUserService;
    @Mock
    private CallerRoleService callerRoleService;

    private AccountManageDomain domain;

    @BeforeEach
    void wire() {
        domain = new AccountManageDomain();
        ReflectionTestUtils.setField(domain, "operatedUserClient", operatedUserClient);
        ReflectionTestUtils.setField(domain, "userRepository", userRepository);
        ReflectionTestUtils.setField(domain, "coreUserService", coreUserService);
        ReflectionTestUtils.setField(domain, "callerRoleService", callerRoleService);
    }

    private AccountDTO account(String username, String... roles) {
        AccountDTO dto = new AccountDTO();
        dto.setUsername(username);
        dto.setFullName(roles.length > 0 ? username + " name" : username);
        dto.setPrimaryRole(roles[0]);
        dto.setRoles(List.of(roles));
        dto.setActive(true);
        dto.setMustChangePassword(false);
        return dto;
    }

    private void pageOf(AccountDTO... accounts) {
        AccountPageResponse page = new AccountPageResponse();
        page.setTotal(accounts.length);
        page.setListAccount(List.of(accounts));
        when(operatedUserClient.listAccounts(any())).thenReturn(Mono.just(Result.success(page)));
    }

    private Pagination<AdminAccountListRequest> page(AdminAccountListRequest filter) {
        Pagination<AdminAccountListRequest> pagination = new Pagination<>();
        pagination.setPage(0);
        pagination.setSize(20);
        pagination.setListData(List.of(filter));
        return pagination;
    }

    // --------------------------------------------------------------------- list

    @Test
    void anAccountShowsEveryRoleItHoldsNotJustItsPrimary() {
        pageOf(account("user01", "SELLER", "WRITER"));
        when(userRepository.findByUserNames(List.of("user01"))).thenReturn(List.of());

        AdminAccountListResponse response = domain.listAccounts(page(new AdminAccountListRequest()), ADMIN);

        assertThat(response.getListUser()).hasSize(1);
        assertThat(response.getListUser().get(0).getRoles()).containsExactly("SELLER", "WRITER");
    }

    @Test
    void theBusinessRowContributesEmailAndTypeThatTheIdentityDoesNotHave() {
        pageOf(account("user01", "SELLER", "WRITER"));
        User business = new User();
        business.setUserName("user01");
        business.setEmail("user01@example.com");
        business.setType("SELLER");
        business.setName("User One");
        when(userRepository.findByUserNames(List.of("user01"))).thenReturn(List.of(business));

        AdminAccountResponse row = domain.listAccounts(page(new AdminAccountListRequest()), ADMIN)
                .getListUser().get(0);

        assertThat(row.getEmail()).isEqualTo("user01@example.com");
        assertThat(row.getBusinessType()).isEqualTo("SELLER");
        assertThat(row.getHasBusinessRow()).isTrue();
    }

    /**
     * Administrators deliberately have no business row, which is why the old list
     * never showed them. Saying so explicitly stops an admin reading a blank email
     * column as lost data.
     */
    @Test
    void anAccountWithNoBusinessRowIsMarkedAsSuchRatherThanShownBlank() {
        pageOf(account("thachnnn", "Admin"));
        when(userRepository.findByUserNames(List.of("thachnnn"))).thenReturn(List.of());

        AdminAccountResponse row = domain.listAccounts(page(new AdminAccountListRequest()), ADMIN)
                .getListUser().get(0);

        assertThat(row.getHasBusinessRow()).isFalse();
        assertThat(row.getEmail()).isNull();
    }

    @Test
    void noRemoteCallIsMadeWhenTheEmailFilterMatchesNobody() {
        AdminAccountListRequest filter = new AdminAccountListRequest();
        filter.setEmail("nosuchperson@example.com");
        when(userRepository.findUserNamesByEmailContaining("nosuchperson@example.com")).thenReturn(List.of());

        AdminAccountListResponse response = domain.listAccounts(page(filter), ADMIN);

        assertThat(response.getTotal()).isZero();
        assertThat(response.getListUser()).isEmpty();
        verifyNoInteractions(operatedUserClient);
    }

    /**
     * Email exists only on the business row, so the filter has to be translated
     * into
     * names and handed over. Dropping it would silently return every account, which
     * is the opposite of what was asked for.
     */
    @Test
    void theEmailFilterIsPassedDownAsAUsernameRestriction() {
        AdminAccountListRequest filter = new AdminAccountListRequest();
        filter.setEmail("example");
        when(userRepository.findUserNamesByEmailContaining("example")).thenReturn(List.of("user01"));
        pageOf();

        domain.listAccounts(page(filter), ADMIN);

        ArgumentCaptor<com.qrpublic.apartment.adapter.user.request.AccountListRequest> sent = ArgumentCaptor
                .forClass(com.qrpublic.apartment.adapter.user.request.AccountListRequest.class);
        verify(operatedUserClient).listAccounts(sent.capture());
        assertThat(sent.getValue().getUsernames()).containsExactly("user01");
    }

    // -------------------------------------------------------------- role changes

    @Test
    void grantingARoleAsksForTheRemoteChangeAndDropsTheCachedVerdict() {
        when(operatedUserClient.addRole(any()))
                .thenReturn(Mono.just(Result.success(account("user01", "SELLER", "WRITER"))));

        AdminAccountResponse updated = domain.grantRole("user01", "WRITER", ADMIN);

        assertThat(updated.getRoles()).containsExactly("SELLER", "WRITER");
        verify(callerRoleService).evict("user01");
    }

    @Test
    void theActingAdminTravelsWithEveryMutation() {
        when(operatedUserClient.revokeRole(any()))
                .thenReturn(Mono.just(Result.success(account("user01", "SELLER"))));

        domain.revokeRole("user01", "WRITER", ADMIN);

        ArgumentCaptor<com.qrpublic.apartment.adapter.user.request.RoleChangeRequest> sent = ArgumentCaptor
                .forClass(com.qrpublic.apartment.adapter.user.request.RoleChangeRequest.class);
        verify(operatedUserClient).revokeRole(sent.capture());
        // The account service cannot know who is asking unless it is told, and its
        // self-guard and audit line both depend on it.
        assertThat(sent.getValue().getActor()).isEqualTo(ADMIN);
        assertThat(sent.getValue().getRole()).isEqualTo("WRITER");
    }

    /**
     * A picker may send a differently-cased value than the stored one. Sending the
     * canonical authority is what keeps the gateway's case-sensitive matchers
     * working.
     */
    @Test
    void aRoleValueIsCanonicalisedBeforeItIsStored() {
        when(operatedUserClient.addRole(any()))
                .thenReturn(Mono.just(Result.success(account("user01", "SELLER", "WRITER"))));

        domain.grantRole("user01", " writer ", ADMIN);

        ArgumentCaptor<com.qrpublic.apartment.adapter.user.request.RoleChangeRequest> sent = ArgumentCaptor
                .forClass(com.qrpublic.apartment.adapter.user.request.RoleChangeRequest.class);
        verify(operatedUserClient).addRole(sent.capture());
        assertThat(sent.getValue().getRole()).isEqualTo("WRITER");
    }

    // -------------------------------------------------------------------- errors

    /**
     * The account service answers a refusal with a status and a reason. Losing the
     * reason would leave the admin staring at "409" with no idea that the fix is to
     * promote another account first.
     */
    @Test
    void aRefusalFromTheAccountServiceKeepsItsReasonAndItsStatus() {
        WebClientResponseException conflict = WebClientResponseException.create(
                409, "Conflict",
                HttpHeaders.EMPTY,
                "{\"success\":false,\"errorCode\":409,\"errorMessage\":\"This is the last active administrator.\"}"
                        .getBytes(),
                null);
        when(operatedUserClient.revokeRole(any())).thenReturn(Mono.error(conflict));

        assertThatThrownBy(() -> domain.revokeRole("thachnnn", "Admin", ADMIN))
                .isInstanceOf(ApplicationException.class)
                .hasMessage("This is the last active administrator.")
                .extracting(e -> ((ApplicationException) e).getErrorCode())
                .isEqualTo(409);
    }

    @Test
    void anUnreachableAccountServiceIsReportedAsSuch() {
        when(operatedUserClient.setAccountStatus(any()))
                .thenReturn(Mono.error(new IllegalStateException("connection refused")));

        assertThatThrownBy(() -> domain.setActive("user01", false, ADMIN))
                .isInstanceOf(ApplicationException.class)
                .hasMessageContaining("unreachable")
                .extracting(e -> ((ApplicationException) e).getErrorCode())
                .isEqualTo(502);
    }

    @Test
    void anUnsuccessfulResultBodySurfacesItsOwnCode() {
        when(operatedUserClient.addRole(any()))
                .thenReturn(Mono.just(Result.<AccountDTO>error(400, "Unknown role: SUPERUSER.")));

        assertThatThrownBy(() -> domain.grantRole("user01", "SUPERUSER", ADMIN))
                .isInstanceOf(ApplicationException.class)
                .hasMessage("Unknown role: SUPERUSER.")
                .extracting(e -> ((ApplicationException) e).getErrorCode())
                .isEqualTo(400);
    }

    @Test
    void anUnknownRoleIsRefusedBeforeAnyRemoteCall() {
        assertThatThrownBy(() -> domain.grantRole("user01", " ", ADMIN))
                .isInstanceOf(ApplicationException.class)
                .hasMessage("A role is required.");

        verifyNoInteractions(operatedUserClient);
    }

    // -------------------------------------------------------------------- removal

    /**
     * Removal deletes the sign-in identity and deliberately keeps the business row,
     * because sale history references it. The response has to say which happened,
     * or
     * an admin cannot tell whether records went with the account.
     */
    @Test
    void removingAnAccountReportsThatBusinessRecordsWereKept() {
        when(operatedUserClient.removeAccount(any()))
                .thenReturn(Mono.just(Result.success(new AccountRemoveResponse())));
        User business = new User();
        business.setUserName("user01");
        when(coreUserService.findUserEntityByUsername("user01")).thenReturn(Optional.of(business));

        var response = domain.remove("user01", ADMIN);

        assertThat(response.getDeleted()).isTrue();
        assertThat(response.getBusinessRowRetained()).isTrue();
        assertThat(response.getMessage()).contains("kept");
        verify(callerRoleService).evict("user01");
    }

    @Test
    void editingAnAccountUpdatesBothStoresSoEveryListingAgrees() {
        when(operatedUserClient.updateAccount(any()))
                .thenReturn(Mono.just(Result.success(account("user01", "SELLER"))));
        User business = new User();
        business.setUserName("user01");
        when(coreUserService.findUserEntityByUsername("user01")).thenReturn(Optional.of(business));

        domain.update("user01", "New Name", "new@example.com", ADMIN);

        verify(coreUserService).updateContactDetailsByAdmin(business, "New Name", "new@example.com");
    }

    @Test
    void editingAnAccountWithNoBusinessRowDoesNotFail() {
        when(operatedUserClient.updateAccount(any()))
                .thenReturn(Mono.just(Result.success(account("thachnnn", "Admin"))));
        when(coreUserService.findUserEntityByUsername("thachnnn")).thenReturn(Optional.empty());

        AdminAccountResponse response = domain.update("thachnnn", "Thach", null, ADMIN);

        assertThat(response.getRoles()).containsExactly("Admin");
        verify(coreUserService, never()).updateContactDetailsByAdmin(any(), any(), any());
    }
}
