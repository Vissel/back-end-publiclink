package com.qrpublic.apartment.service;

import com.qrpublic.apartment.adapter.authentication.request.FindUserRequest;
import com.qrpublic.apartment.adapter.authentication.response.FindUserResponse;
import com.qrpublic.apartment.integration.OperatedUserClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * An admin acts for any seller, and every seller-scoped check asks this service
 * only after the owner comparison failed. The owner path therefore stays free
 * of remote calls, and an account service that cannot answer must never widen
 * access - it answers "not an admin" instead of failing the seller's page.
 */
@ExtendWith(MockitoExtension.class)
class CallerRoleServiceTest {

    @Mock
    private OperatedUserClient operatedUserClient;
    @InjectMocks
    private CallerRoleService service;

    private void answerRole(String role) {
        FindUserResponse user = new FindUserResponse();
        user.setUserName("caller");
        user.setRole(role);
        when(operatedUserClient.findUserByUsername(any(FindUserRequest.class)))
                .thenReturn(Mono.just(user));
    }

    @Test
    void theOwnerIsAcceptedWithoutARoleLookup() {
        assertThat(service.isOwnerOrAdmin("seller01", "seller01")).isTrue();

        verifyNoInteractions(operatedUserClient);
    }

    @Test
    void anAdminCallerActsForAnyOwner() {
        answerRole("Admin");

        assertThat(service.isOwnerOrAdmin("admin01", "seller01")).isTrue();

        ArgumentCaptor<FindUserRequest> captor = ArgumentCaptor.forClass(FindUserRequest.class);
        verify(operatedUserClient).findUserByUsername(captor.capture());
        assertThat(captor.getValue().getUserName()).isEqualTo("admin01");
    }

    @Test
    void theRoleComparisonIgnoresCaseAndPadding() {
        answerRole("  ADMIN ");

        assertThat(service.isAdmin("admin01")).isTrue();
    }

    @Test
    void anotherSellerIsNotTheOwnerAndNotAnAdmin() {
        answerRole("SELLER");

        assertThat(service.isOwnerOrAdmin("seller02", "seller01")).isFalse();
    }

    @Test
    void aBlankCallerIsNeitherOwnerNorAdmin() {
        assertThat(service.isOwnerOrAdmin("", "seller01")).isFalse();
        assertThat(service.isOwnerOrAdmin(null, "seller01")).isFalse();
        assertThat(service.isAdmin("   ")).isFalse();

        verifyNoInteractions(operatedUserClient);
    }

    @Test
    void anUnreachableAccountServiceNeverWidensAccess() {
        when(operatedUserClient.findUserByUsername(any(FindUserRequest.class)))
                .thenReturn(Mono.error(new IllegalStateException("connection refused")));

        assertThat(service.isOwnerOrAdmin("admin01", "seller01")).isFalse();
    }

    @Test
    void aMissingAccountIsNotAnAdmin() {
        when(operatedUserClient.findUserByUsername(any(FindUserRequest.class)))
                .thenReturn(Mono.empty());

        assertThat(service.isAdmin("ghost")).isFalse();
    }

    @Test
    void theRoleIsCachedForRepeatedChecks() {
        answerRole("Admin");

        assertThat(service.isAdmin("admin01")).isTrue();
        assertThat(service.isAdmin("admin01")).isTrue();
        assertThat(service.isOwnerOrAdmin("admin01", "seller01")).isTrue();

        verify(operatedUserClient, times(1)).findUserByUsername(any(FindUserRequest.class));
    }
}
