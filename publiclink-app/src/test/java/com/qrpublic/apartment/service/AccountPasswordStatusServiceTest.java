package com.qrpublic.apartment.service;

import com.qrpublic.apartment.adapter.authentication.request.FindUserRequest;
import com.qrpublic.apartment.adapter.template.Result;
import com.qrpublic.apartment.adapter.user.response.UserPasswordStatusResponse;
import com.qrpublic.apartment.exception.ApplicationException;
import com.qrpublic.apartment.integration.OperatedUserClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * publiclink-app asks the account service for password readiness rather than
 * trusting its local authentication_method cache. A missing account reads as
 * "not set"; an unavailable account service must fail visibly instead of
 * silently mislabelling every buyer.
 */
@ExtendWith(MockitoExtension.class)
class AccountPasswordStatusServiceTest {

    @Mock
    private OperatedUserClient operatedUserClient;
    @InjectMocks
    private AccountPasswordStatusService service;

    private UserPasswordStatusResponse status(boolean passwordSet) {
        UserPasswordStatusResponse response = new UserPasswordStatusResponse();
        response.setUserName("X-964211");
        response.setPasswordSet(passwordSet);
        return response;
    }

    private void answer(Result<UserPasswordStatusResponse> answer) {
        when(operatedUserClient.passwordStatus(any(FindUserRequest.class)))
                .thenReturn(Mono.justOrEmpty(answer));
    }

    @Test
    void readsTheAccountServicesTrueStatusForTheRequestedUsername() {
        answer(Result.success(status(true)));

        assertThat(service.isPasswordSet("X-964211")).isTrue();

        ArgumentCaptor<FindUserRequest> captor = ArgumentCaptor.forClass(FindUserRequest.class);
        verify(operatedUserClient).passwordStatus(captor.capture());
        assertThat(captor.getValue().getUserName()).isEqualTo("X-964211");
    }

    @Test
    void readsTheAccountServicesFalseStatus() {
        answer(Result.success(status(false)));

        assertThat(service.isPasswordSet("X-964211")).isFalse();
    }

    @Test
    void aMissingAccountIsNotSetRatherThanAnOutage() {
        answer(Result.<UserPasswordStatusResponse>error(404, "User not found"));

        assertThat(service.isPasswordSet("X-964211")).isFalse();
    }

    @Test
    void anUnavailableAccountServiceIsNotSilentlyTreatedAsNotSet() {
        when(operatedUserClient.passwordStatus(any(FindUserRequest.class)))
                .thenReturn(Mono.error(new IllegalStateException("connection refused")));

        assertThatThrownBy(() -> service.isPasswordSet("X-964211"))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode").isEqualTo(502);
    }

    @Test
    void anEmptyAnswerIsAnOutage() {
        when(operatedUserClient.passwordStatus(any(FindUserRequest.class))).thenReturn(Mono.empty());

        assertThatThrownBy(() -> service.isPasswordSet("X-964211"))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode").isEqualTo(502);
    }

    @Test
    void aSuccessfulAnswerWithoutDataIsAnOutage() {
        answer(Result.success(null));

        assertThatThrownBy(() -> service.isPasswordSet("X-964211"))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode").isEqualTo(502);
    }

    @Test
    void anAccountServiceFailureIsAnOutage() {
        answer(Result.<UserPasswordStatusResponse>error(500, "Server error"));

        assertThatThrownBy(() -> service.isPasswordSet("X-964211"))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode").isEqualTo(502);
    }

    @Test
    void aBlankUsernameNeedsNoRemoteCall() {
        assertThat(service.isPasswordSet(" ")).isFalse();
        verify(operatedUserClient, never()).passwordStatus(any());
    }
}
