package com.qrpublic.apartment.user.service;

import com.qrpublic.apartment.user.entity.UserEntity;
import com.qrpublic.apartment.user.entity.UserRoleEntity;
import com.qrpublic.apartment.user.exception.AccountGuardException;
import com.qrpublic.apartment.user.repository.UserRoleRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * What an account is allowed to be, at the one place that decides it.
 *
 * The behaviour that matters is that roles ADD and SUBTRACT and never replace.
 * A
 * seller who is granted WRITER must still be a seller afterwards, and one who
 * is
 * revoked WRITER must still be a seller - because losing SELLER silently would
 * cost
 * that person their whole workspace, and a single-choice role field is exactly
 * how
 * that has been done before. The refusals matter just as much: leaving an
 * account
 * with no role, or an organisation with no administrator, are both
 * unrecoverable
 * through the UI they were caused from.
 */
@ExtendWith(MockitoExtension.class)
class AccountRoleServiceTest {

    private static final String USER_ID = "u-1";
    private static final String ADMIN_ACTOR = "thachnnn";

    @Mock
    private UserRoleRepository roleRepository;

    private AccountRoleService service;

    @BeforeEach
    void wire() {
        service = new AccountRoleService();
        ReflectionTestUtils.setField(service, "roleRepository", roleRepository);
    }

    private UserEntity account(String primaryRole, String... extraRoles) {
        UserEntity account = new UserEntity();
        account.setUserId(USER_ID);
        account.setUsername("user01");
        account.setRole(primaryRole);
        account.setIsActive(true);

        List<UserRoleEntity> grants = new ArrayList<>();
        // The primary role is itself a grant once the migration has run.
        grants.add(new UserRoleEntity(USER_ID, primaryRole, "migration"));
        for (String extra : extraRoles) {
            grants.add(new UserRoleEntity(USER_ID, extra, ADMIN_ACTOR));
        }
        // Lenient: a refusal that happens before any read (an unknown role name)
        // would otherwise fail the test for not using this stub.
        lenient().when(roleRepository.findByUserId(USER_ID)).thenReturn(grants);
        return account;
    }

    // ------------------------------------------------------------------- granting

    @Test
    void grantingWriterLeavesSellerInPlace() {
        UserEntity seller = account("SELLER");
        when(roleRepository.existsByUserIdAndRole(USER_ID, "WRITER")).thenReturn(false);

        List<String> roles = service.grant(seller, "WRITER", ADMIN_ACTOR);

        assertThat(roles).containsExactly("SELLER", "WRITER");
        assertThat(seller.getRole()).isEqualTo("SELLER");
        verify(roleRepository).save(any(UserRoleEntity.class));
    }

    @Test
    void grantingARoleTheAccountAlreadyHasIsAHarmlessNoOp() {
        UserEntity seller = account("SELLER", "WRITER");
        when(roleRepository.existsByUserIdAndRole(USER_ID, "WRITER")).thenReturn(true);

        List<String> roles = service.grant(seller, "WRITER", ADMIN_ACTOR);

        assertThat(roles).containsExactly("SELLER", "WRITER");
        verify(roleRepository, never()).save(any(UserRoleEntity.class));
    }

    @Test
    void theStoreNeverSeesTwoRowsForTheSameGrant() {
        UserEntity seller = account("SELLER");
        when(roleRepository.existsByUserIdAndRole(USER_ID, "WRITER")).thenReturn(false);

        service.grant(seller, "WRITER", ADMIN_ACTOR);

        ArgumentCaptor<UserRoleEntity> saved = ArgumentCaptor.forClass(UserRoleEntity.class);
        verify(roleRepository).save(saved.capture());
        assertThat(saved.getValue().getRole()).isEqualTo("WRITER");
        assertThat(saved.getValue().getUserId()).isEqualTo(USER_ID);
        assertThat(saved.getValue().getGrantedBy()).isEqualTo(ADMIN_ACTOR);
    }

    @Test
    void anUnknownRoleIsRefusedRatherThanStored() {
        UserEntity seller = account("SELLER");

        assertThatThrownBy(() -> service.grant(seller, "SUPERUSER", ADMIN_ACTOR))
                .isInstanceOf(AccountGuardException.class)
                .hasMessageContaining("SUPERUSER");

        verify(roleRepository, never()).save(any(UserRoleEntity.class));
    }

    // ------------------------------------------------------------------ revoking

    @Test
    void revokingWriterKeepsSellerAndKeepsThePrimaryRole() {
        UserEntity seller = account("SELLER", "WRITER");

        List<String> roles = service.revoke(seller, "WRITER", ADMIN_ACTOR);

        assertThat(roles).containsExactly("SELLER");
        assertThat(seller.getRole()).isEqualTo("SELLER");
    }

    /**
     * The column must follow the set. An account whose primary SELLER was revoked
     * while it also held WRITER has to report SELLER no longer - otherwise every
     * single-value reader (the JWT role claim, the workspace router) keeps treating
     * it as a seller it is not.
     */
    @Test
    void revokingThePrimaryRolePromotesTheMostSeniorRemainingRole() {
        UserEntity adminSeller = account("Admin", "SELLER", "WRITER");
        when(roleRepository.countActiveHoldingAny(anyCollection(), eq(USER_ID))).thenReturn(2L);

        List<String> roles = service.revoke(adminSeller, "Admin", ADMIN_ACTOR);

        assertThat(adminSeller.getRole()).isEqualTo("SELLER");
        assertThat(roles).containsExactly("SELLER", "WRITER");
    }

    @Test
    void revokingTheOnlyRoleLeftIsRefused() {
        UserEntity seller = account("SELLER");

        assertThatThrownBy(() -> service.revoke(seller, "SELLER", ADMIN_ACTOR))
                .isInstanceOf(AccountGuardException.class)
                .hasMessageContaining("only role");
    }

    @Test
    void revokingARoleTheAccountDoesNotHoldChangesNothing() {
        UserEntity seller = account("SELLER");

        List<String> roles = service.revoke(seller, "WRITER", ADMIN_ACTOR);

        assertThat(roles).containsExactly("SELLER");
        verify(roleRepository, never()).delete(any(UserRoleEntity.class));
    }

    @Test
    void anAdminCannotRevokeTheirOwnAdministratorRole() {
        UserEntity admin = account("Admin", "SELLER");

        assertThatThrownBy(() -> service.revoke(admin, "Admin", "user01"))
                .isInstanceOf(AccountGuardException.class)
                .hasMessageContaining("your own administrator role");
    }

    @Test
    void theLastActiveAdministratorCannotBeStripped() {
        UserEntity admin = account("Admin", "SELLER");
        when(roleRepository.countActiveHoldingAny(anyCollection(), eq(USER_ID))).thenReturn(0L);

        assertThatThrownBy(() -> service.revoke(admin, "Admin", ADMIN_ACTOR))
                .isInstanceOf(AccountGuardException.class)
                .hasMessageContaining("last active administrator");
    }

    @Test
    void revokingWriterDoesNotTripTheAdministratorGuard() {
        UserEntity admin = account("SELLER", "WRITER");

        List<String> roles = service.revoke(admin, "WRITER", ADMIN_ACTOR);

        assertThat(roles).containsExactly("SELLER");
        verify(roleRepository, never()).countActiveHoldingAny(anyCollection(), anyString());
    }

    // ------------------------------------------------------------------ reading

    @Test
    void anUnrecognisedLegacyPrimaryRoleIsStillReported() {
        UserEntity drifted = new UserEntity();
        drifted.setUserId(USER_ID);
        drifted.setUsername("legacy01");
        drifted.setRole("Seller");
        when(roleRepository.findByUserId(USER_ID)).thenReturn(List.of());

        // Dropping it would have made the gateway authenticate this account as
        // anonymous, locking a working person out of everything.
        assertThat(service.rolesOf(USER_ID, "Seller")).containsExactly("Seller");
    }

    @Test
    void aBlankUserIdStillYieldsItsPrimaryRole() {
        assertThat(service.rolesOf(null, "SELLER")).containsExactly("SELLER");
        verify(roleRepository, never()).findByUserId(any());
    }

    @Test
    void combinedGrantsPutThePrimaryRoleFirstWithoutDuplicates() {
        List<UserRoleEntity> grants = List.of(
                new UserRoleEntity(USER_ID, "WRITER", ADMIN_ACTOR),
                new UserRoleEntity(USER_ID, "SELLER", "migration"));

        assertThat(service.combineRoles(grants, "SELLER")).containsExactly("SELLER", "WRITER");
    }

    // ------------------------------------------------------------------ mirroring

    @Test
    void mirroringThePrimaryRoleOnlyEverAdds() {
        when(roleRepository.existsByUserIdAndRole(USER_ID, "SELLER")).thenReturn(false);

        service.mirrorPrimaryRole(USER_ID, "SELLER", "provisioned");

        verify(roleRepository).save(any(UserRoleEntity.class));
        verify(roleRepository, never()).delete(any(UserRoleEntity.class));
        verify(roleRepository, never()).deleteByUserId(any());
    }

    /**
     * A profile save or a password reset must not resurrect a role an admin
     * revoked.
     * Only the create paths seed the join table.
     */
    @Test
    void anUnrecognisedRoleIsNotMirroredIntoTheJoinTable() {
        service.mirrorPrimaryRole(USER_ID, "SomeFreeText", "provisioned");

        verify(roleRepository, never()).save(any(UserRoleEntity.class));
    }

    @Test
    void removingAnAccountTakesItsGrantsWithIt() {
        service.deleteAllFor(USER_ID);

        verify(roleRepository).deleteByUserId(USER_ID);
    }

    @Test
    void aGuardCheckTreatsBothAdminRolesAsAdministrator() {
        UserEntity badmintonAdmin = account("Badminton_Admin", "SELLER");
        when(roleRepository.countActiveHoldingAny(anyCollection(), eq(USER_ID))).thenReturn(0L);

        assertThatThrownBy(() -> service.assertAdminRemains(badmintonAdmin, "deactivate"))
                .isInstanceOf(AccountGuardException.class)
                .hasMessageContaining("last active administrator");
    }

    @Test
    void aPlainSellerCanBeDeactivatedWithoutEndangeringTheWorkspace() {
        UserEntity seller = account("SELLER", "WRITER");

        service.assertAdminRemains(seller, "deactivate");

        verify(roleRepository, never()).countActiveHoldingAny(anyCollection(), any());
    }

    @Test
    void aSecondaryAdminGrantCountsAsAnAdministrator() {
        UserEntity seller = account("SELLER", "Admin");

        assertThat(service.holdsAdminRole(seller)).isTrue();
    }

    @Test
    void anAdminCannotDeactivateOrRemoveTheirOwnAccount() {
        UserEntity admin = account("Admin", "SELLER");

        assertThatThrownBy(() -> service.assertNotSelf(admin, "user01", "deactivate"))
                .isInstanceOf(AccountGuardException.class)
                .hasMessageContaining("your own account");

        service.assertNotSelf(admin, ADMIN_ACTOR, "deactivate");
    }

    /**
     * Two admins clicking Add at once both pass the pre-check and one insert loses
     * on the unique key. That is a successful grant, not a failure - reporting it
     * as
     * one would have the dialog show an error for work that is already done.
     */
    @Test
    void aLostRaceOnTheUniqueKeySettlesAsAlreadyGranted() {
        UserEntity seller = account("SELLER");
        when(roleRepository.existsByUserIdAndRole(USER_ID, "WRITER")).thenReturn(false, true);
        when(roleRepository.save(any(UserRoleEntity.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate entry"));

        assertThatCode(() -> service.grant(seller, "WRITER", ADMIN_ACTOR))
                .doesNotThrowAnyException();
    }

    /** A save failure that is NOT the duplicate key must still reach the admin. */
    @Test
    void aRealSaveFailureIsNotSwallowed() {
        UserEntity seller = account("SELLER");
        when(roleRepository.existsByUserIdAndRole(USER_ID, "WRITER")).thenReturn(false, false);
        when(roleRepository.save(any(UserRoleEntity.class)))
                .thenThrow(new DataIntegrityViolationException("database is read-only"));

        assertThatThrownBy(() -> service.grant(seller, "WRITER", ADMIN_ACTOR))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
