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

import java.util.List;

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

    private void answerRoles(String primaryRole, String... roles) {
        FindUserResponse user = new FindUserResponse();
        user.setUserName("caller");
        user.setRole(primaryRole);
        user.setRoles(List.of(roles));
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

    /**
     * Multi-role made the single column an incomplete answer.
     *
     * An account can now be a seller that was granted Admin as a secondary role. If
     * this only read {@code user_tbl.role}, that person would pass the gateway's
     * admin
     * routes and then be refused owner access to every seller page inside this
     * service - admin-capable in one place and not in the other.
     */
    @Test
    void anAdminRoleGrantedAlongsideSellerIsStillAnAdmin() {
        answerRoles("SELLER", "SELLER", "WRITER", "Admin");

        assertThat(service.isAdmin("user01")).isTrue();
        assertThat(service.isOwnerOrAdmin("user01", "seller01")).isTrue();
    }

    @Test
    void badmintonAdminCountsAsAnAdminJustAsTheGatewayDoes() {
        answerRoles("Badminton_Admin", "Badminton_Admin", "WRITER");

        assertThat(service.isAdmin("ba01")).isTrue();
    }

    @Test
    void aSellerAndWriterWithoutAnAdminRoleIsStillNotAnAdmin() {
        answerRoles("SELLER", "SELLER", "WRITER");

        assertThat(service.isAdmin("user01")).isFalse();
    }

    /**
     * The user-management screen calls this right after it changes a role, so the
     * acting admin stops being judged on the answer from up to five minutes ago.
     */
    @Test
    void evictingForcesTheNextCheckToReReadTheAccount() {
        answerRoles("SELLER", "SELLER");
        assertThat(service.isAdmin("user01")).isFalse();

        answerRoles("SELLER", "SELLER", "Admin");
        assertThat(service.isAdmin("user01")).isFalse();

        service.evict("user01");

        assertThat(service.isAdmin("user01")).isTrue();
        verify(operatedUserClient, times(2)).findUserByUsername(any(FindUserRequest.class));
    }

    @Test
    void evictingABlankNameIsHarmless() {
        service.evict(null);
        service.evict("  ");

        verifyNoInteractions(operatedUserClient);
    }
}
