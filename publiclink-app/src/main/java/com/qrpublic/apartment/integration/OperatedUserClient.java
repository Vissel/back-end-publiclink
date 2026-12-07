package com.qrpublic.apartment.integration;

import com.qrpublic.apartment.adapter.authentication.request.FindUserRequest;
import com.qrpublic.apartment.adapter.authentication.response.FindUserAuthenResponse;
import com.qrpublic.apartment.adapter.authentication.response.FindUserResponse;
import com.qrpublic.apartment.adapter.template.Result;
import com.qrpublic.apartment.adapter.user.request.AccountListRequest;
import com.qrpublic.apartment.adapter.user.request.AccountRemoveRequest;
import com.qrpublic.apartment.adapter.user.request.AccountStatusRequest;
import com.qrpublic.apartment.adapter.user.request.AccountUpdateRequest;
import com.qrpublic.apartment.adapter.user.request.CreateAccountOnlyRequest;
import com.qrpublic.apartment.adapter.user.request.GenerateAccountRequest;
import com.qrpublic.apartment.adapter.user.request.OwnPasswordChangeRequest;
import com.qrpublic.apartment.adapter.user.request.RoleChangeRequest;
import com.qrpublic.apartment.adapter.user.request.UserChangePasswordRequest;
import com.qrpublic.apartment.adapter.user.request.UserRegisterRequest;
import com.qrpublic.apartment.adapter.user.request.UserRemoveRequest;
import com.qrpublic.apartment.adapter.user.request.UserUserAuthRequest;
import com.qrpublic.apartment.adapter.user.response.AccountDTO;
import com.qrpublic.apartment.adapter.user.response.AccountPageResponse;
import com.qrpublic.apartment.adapter.user.response.AccountRemoveResponse;
import com.qrpublic.apartment.adapter.user.response.CreateAccountOnlyResponse;
import com.qrpublic.apartment.adapter.user.response.UserRegisterResponse;
import com.qrpublic.apartment.adapter.user.response.UserChangePasswordResponse;
import com.qrpublic.apartment.adapter.user.response.UserPasswordStatusResponse;
import com.qrpublic.apartment.adapter.user.response.UserRemoveResponse;
import com.qrpublic.apartment.adapter.user.response.UserUserAuthResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

@Component
public class OperatedUserClient {

    private final WebClient webClient;

    public OperatedUserClient(@Value("${user.service.url:http://localhost:8082}/api/v1/user") String userServiceUrl) {
        this.webClient = WebClient.builder().baseUrl(userServiceUrl).build();
    }

    public Mono<FindUserResponse> findUserByUsername(FindUserRequest request) {
        return webClient.post()
                .uri("/findByUsername")
                .bodyValue(request)
                .retrieve()
                .bodyToMono(FindUserResponse.class);
    }

    /**
     * Read whether the account holder has chosen a password. Business failures
     * stay inside the Result body (HTTP 200), including "account not found".
     */
    public Mono<Result<UserPasswordStatusResponse>> passwordStatus(FindUserRequest request) {
        return webClient.post()
                .uri("/passwordStatus")
                .bodyValue(request)
                .retrieve()
                .bodyToMono(new ParameterizedTypeReference<Result<UserPasswordStatusResponse>>() {
                });
    }

    public Mono<FindUserAuthenResponse> findUserAuthenByUsername(FindUserRequest request) {
        return webClient.post()
                .uri("/findAuthenByUsername")
                .bodyValue(request)
                .retrieve()
                .bodyToMono(FindUserAuthenResponse.class);
    }

    public Mono<Result<UserRegisterResponse>> createUser(UserRegisterRequest request) {
        return webClient.post()
                .uri("/createUser")
                .bodyValue(request)
                .retrieve()
                .bodyToMono(new ParameterizedTypeReference<Result<UserRegisterResponse>>() {
                });
    }

    /**
     * Create-or-reset an account with a generated password that is never
     * returned to this service; the setup link flow sets the real one.
     */
    public Mono<Result<UserRegisterResponse>> generateAccount(GenerateAccountRequest request) {
        return webClient.post()
                .uri("/generateAccount")
                .bodyValue(request)
                .retrieve()
                .bodyToMono(new ParameterizedTypeReference<Result<UserRegisterResponse>>() {
                });
    }

    /**
     * Set the real password at the end of the setup/reset link flow. The
     * password is RSA-encrypted by the browser and decrypted by the user
     * service, same transport as the seller register flow.
     */
    public Mono<Result<UserChangePasswordResponse>> changePassword(UserChangePasswordRequest request) {
        return webClient.post()
                .uri("/changePassword")
                .bodyValue(request)
                .retrieve()
                .bodyToMono(new ParameterizedTypeReference<Result<UserChangePasswordResponse>>() {
                });
    }

    /**
     * Change an own password: the account service verifies the current one
     * against the stored hash before it writes the new one. Business failures
     * come back inside the Result body (HTTP 200), so a wrong current password
     * is a readable answer rather than a transport error.
     */
    public Mono<Result<UserChangePasswordResponse>> changeOwnPassword(OwnPasswordChangeRequest request) {
        return webClient.post()
                .uri("/changeOwnPassword")
                .bodyValue(request)
                .retrieve()
                .bodyToMono(new ParameterizedTypeReference<Result<UserChangePasswordResponse>>() {
                });
    }

    public Mono<Result<UserRemoveResponse>> deleteUser(UserRemoveRequest request) {
        return webClient.post()
                .uri("/deleteUser")
                .bodyValue(request)
                .retrieve()
                .bodyToMono(new ParameterizedTypeReference<Result<UserRemoveResponse>>() {
                });
    }

    public Mono<Result<UserUserAuthResponse>> createUserAuth(UserUserAuthRequest request) {
        return webClient.post()
                .uri("/createUserAndUserAuth")
                .bodyValue(request)
                .retrieve()
                .bodyToMono(new ParameterizedTypeReference<Result<UserUserAuthResponse>>() {
                });
    }

    public Mono<Result<UserRegisterResponse>> updateUser(UserRegisterRequest request) {
        return webClient.put()
                .uri("/{username}", request.getUserName())
                .bodyValue(request)
                .retrieve()
                .bodyToMono(new ParameterizedTypeReference<Result<UserRegisterResponse>>() {
                });
    }

    // ------------------------------------------------------------------ account
    // administration. Reached server-to-server: the account service fences
    // /api/v1/user/manage/** at the gateway with denyAll, so only a caller already
    // inside the trust boundary (this service, admin-authenticated by its own
    // /admin/v1 route) can drive a role grant, a deactivation or a removal.

    /** One page of identity accounts with their full role sets. */
    public Mono<Result<AccountPageResponse>> listAccounts(AccountListRequest request) {
        return webClient.post()
                .uri("/manage/list")
                .bodyValue(request)
                .retrieve()
                .bodyToMono(new ParameterizedTypeReference<Result<AccountPageResponse>>() {
                });
    }

    /**
     * Grant one role, leaving every other grant on the account untouched.
     */
    public Mono<Result<AccountDTO>> addRole(RoleChangeRequest request) {
        return webClient.post()
                .uri("/manage/roles/add")
                .bodyValue(request)
                .retrieve()
                .bodyToMono(new ParameterizedTypeReference<Result<AccountDTO>>() {
                });
    }

    public Mono<Result<AccountDTO>> revokeRole(RoleChangeRequest request) {
        return webClient.post()
                .uri("/manage/roles/revoke")
                .bodyValue(request)
                .retrieve()
                .bodyToMono(new ParameterizedTypeReference<Result<AccountDTO>>() {
                });
    }

    public Mono<Result<AccountDTO>> setAccountStatus(AccountStatusRequest request) {
        return webClient.post()
                .uri("/manage/status")
                .bodyValue(request)
                .retrieve()
                .bodyToMono(new ParameterizedTypeReference<Result<AccountDTO>>() {
                });
    }

    public Mono<Result<AccountDTO>> updateAccount(AccountUpdateRequest request) {
        return webClient.post()
                .uri("/manage/update")
                .bodyValue(request)
                .retrieve()
                .bodyToMono(new ParameterizedTypeReference<Result<AccountDTO>>() {
                });
    }

    /**
     * Deletes the sign-in identity only. This is the one call here that is not
     * reversible, so a refusal must surface to the admin rather than be swallowed.
     */
    public Mono<Result<AccountRemoveResponse>> removeAccount(AccountRemoveRequest request) {
        return webClient.post()
                .uri("/manage/remove")
                .bodyValue(request)
                .retrieve()
                .bodyToMono(new ParameterizedTypeReference<Result<AccountRemoveResponse>>() {
                });
    }

    /**
     * Create-only provisioning for the yoga buyer-plan NEW branch. Server-to-
     * server only (the manage namespace is gateway-denied). A taken username
     * comes back as a 409 refusal inside the Result body, never as a reset of
     * the existing account, which is what {@link #generateAccount} would do.
     */
    public Mono<Result<CreateAccountOnlyResponse>> createAccountOnly(CreateAccountOnlyRequest request) {
        return webClient.post()
                .uri("/manage/createAccountOnly")
                .bodyValue(request)
                .retrieve()
                .bodyToMono(new ParameterizedTypeReference<Result<CreateAccountOnlyResponse>>() {
                });
    }

}
