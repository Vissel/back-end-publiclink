package com.qrpublic.apartment.user.service;

import com.qrpublic.apartment.adapter.template.Result;
import com.qrpublic.apartment.user.core.UserServiceCore;
import com.qrpublic.apartment.user.model.User;
import com.qrpublic.apartment.user.service.response.UserPasswordStatusResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The account service owns the only authoritative password state. A generated
 * first password still sits behind must-change-password until the setup link is
 * redeemed, while a legacy account with no flag and a stored hash is ready.
 */
@ExtendWith(MockitoExtension.class)
class UserServiceImplPasswordStatusTest {

    @Mock
    private UserServiceCore userServiceCore;
    @Mock
    private PlatformTransactionManager transactionManager;

    private UserServiceImpl service;

    @BeforeEach
    void wireService() {
        service = new UserServiceImpl(transactionManager);
        ReflectionTestUtils.setField(service, "userServiceCore", userServiceCore);
    }

    private User account(String password, Boolean mustChangePassword) {
        User account = new User();
        account.setUsername("X-964211");
        account.setPassword(password);
        account.setMustChangePassword(mustChangePassword);
        return account;
    }

    @Test
    void anExistingAccountWithAChosenPasswordIsSet() {
        when(userServiceCore.doFindUserByUsername("X-964211"))
                .thenReturn(account("stored-bcrypt-hash", false));

        Result<UserPasswordStatusResponse> result = service.passwordStatus("X-964211").block();

        assertThat(result.isSuccess()).isTrue();
        assertThat(result.getData().getUserName()).isEqualTo("X-964211");
        assertThat(result.getData().isPasswordSet()).isTrue();
    }

    @Test
    void aGeneratedPasswordBehindASetupTicketIsNotSet() {
        when(userServiceCore.doFindUserByUsername("X-964211"))
                .thenReturn(account("generated-bcrypt-hash", true));

        Result<UserPasswordStatusResponse> result = service.passwordStatus("X-964211").block();

        assertThat(result.isSuccess()).isTrue();
        assertThat(result.getData().isPasswordSet()).isFalse();
    }

    @Test
    void aLegacyStoredPasswordWithoutTheFlagIsSet() {
        when(userServiceCore.doFindUserByUsername("X-964211"))
                .thenReturn(account("legacy-bcrypt-hash", null));

        Result<UserPasswordStatusResponse> result = service.passwordStatus("X-964211").block();

        assertThat(result.getData().isPasswordSet()).isTrue();
    }

    @Test
    void anAccountWithoutAnyPasswordIsNotSet() {
        when(userServiceCore.doFindUserByUsername("X-964211"))
                .thenReturn(account("  ", false));

        Result<UserPasswordStatusResponse> result = service.passwordStatus("X-964211").block();

        assertThat(result.getData().isPasswordSet()).isFalse();
    }

    @Test
    void anUnknownAccountIsReportedAsNotFound() {
        when(userServiceCore.doFindUserByUsername("missing")).thenReturn(null);

        Result<UserPasswordStatusResponse> result = service.passwordStatus("missing").block();

        assertThat(result.isSuccess()).isFalse();
        assertThat(result.getErrorCode()).isEqualTo(404);
    }

    @Test
    void aBlankUsernameNeverReachesTheAccountLookup() {
        Result<UserPasswordStatusResponse> result = service.passwordStatus("  ").block();

        assertThat(result.isSuccess()).isFalse();
        assertThat(result.getErrorCode()).isEqualTo(400);
        verify(userServiceCore, never()).doFindUserByUsername("  ");
    }
}
