package com.qrpublic.apartment.user.service;

import com.qrpublic.apartment.adapter.template.Result;
import com.qrpublic.apartment.adapter.user.request.SuperAdminResetPasswordRequest;
import com.qrpublic.apartment.adapter.user.response.SuperAdminPassChangeResponse;
import com.qrpublic.apartment.adapter.user.response.SuperAdminResetPasswordResponse;
import com.qrpublic.apartment.user.service.request.ChangeOwnPasswordRequest;
import com.qrpublic.apartment.user.service.request.ChangePasswordRequest;
import com.qrpublic.apartment.user.service.request.CreateUserAuthRequest;
import com.qrpublic.apartment.user.service.request.UserCreateRequest;
import com.qrpublic.apartment.user.service.request.UserDeleteRequest;
import com.qrpublic.apartment.user.service.request.UserUpdateRequest;
import com.qrpublic.apartment.user.service.response.AvatarResponse;
import com.qrpublic.apartment.user.service.response.ChangePasswordResponse;
import com.qrpublic.apartment.user.service.response.CreateUserAuthResponse;
import com.qrpublic.apartment.user.service.response.FoundUserResponse;
import com.qrpublic.apartment.user.service.response.RegisterAdminResponse;
import com.qrpublic.apartment.user.service.response.UserCreateResponse;
import com.qrpublic.apartment.user.service.response.UserDeleteResponse;
import com.qrpublic.apartment.user.service.response.UserPasswordStatusResponse;
import com.qrpublic.apartment.user.service.response.UserUpdateResponse;
import reactor.core.publisher.Mono;

public interface UserService {

    Mono<Result<FoundUserResponse>> findByUserName(String userName);

    /**
     * Whether the account holder has chosen a password. A generated first
     * password behind must-change-password is not considered set.
     */
    Mono<Result<UserPasswordStatusResponse>> passwordStatus(String userName);

    Mono<Result<UserCreateResponse>> createUser(UserCreateRequest userCreateRequest);

    Mono<Result<UserUpdateResponse>> updateUser(UserUpdateRequest userUpdateRequest);

    Mono<Result<UserDeleteResponse>> deleteUserByUsername(UserDeleteRequest userRemoveRequest);

    Mono<Result<CreateUserAuthResponse>> createUserAuth(CreateUserAuthRequest createUserAuthRequest);

    Mono<Result<RegisterAdminResponse>> registerAdmin(String userName, String role);

    Mono<Result<RegisterAdminResponse>> resetChangeTicket(String userName);

    /**
     * Step 1 of the local admin password change: mails a one-time 6-digit code
     * and returns the single-use ticket that redeems it. The account must exist
     * and hold an allowed admin role, and no mail is dispatched unless both
     * checks pass.
     */
    Mono<Result<SuperAdminPassChangeResponse>> requestAdminPasswordChange(String userName);

    /**
     * Step 2: redeems the ticket with the mailed code and installs the new
     * password. Nothing is written unless the ticket is live, unused and
     * code-matched.
     */
    Mono<Result<SuperAdminResetPasswordResponse>> resetAdminPassword(SuperAdminResetPasswordRequest request);

    /**
     * Create an account with a generated first password (never returned) or
     * reset an existing one the same way and re-arm must-change-password.
     * The real password is set later via the single-use setup link.
     */
    Mono<Result<UserCreateResponse>> generateAccount(String userName, String fullName, String role);

    /**
     * Create-only provisioning: installs a generated first password (never
     * returned) and re-arms must-change-password for a brand-new username. Unlike
     * {@link #generateAccount}, which resets whatever account already holds that
     * name, this refuses with 409 and mutates nothing when the username is taken,
     * so the yoga buyer-plan NEW branch can never hijack an existing identity.
     */
    Mono<Result<UserCreateResponse>> createAccountOnly(String userName, String fullName, String role);

    Mono<Result<ChangePasswordResponse>> changePassword(ChangePasswordRequest changePasswordRequest);

    /**
     * Change an own password: the current one is verified against the stored
     * hash first, so a stolen token alone cannot take an account over.
     */
    Mono<Result<ChangePasswordResponse>> changeOwnPassword(ChangeOwnPasswordRequest request);

    /** Own profile picture; a success with a null dataUrl means "none uploaded". */
    Mono<Result<AvatarResponse>> findAvatar(String userName);

    /** Replace, or with a blank dataUrl delete, the own profile picture. */
    Mono<Result<AvatarResponse>> saveAvatar(String userName, String dataUrl);

}
