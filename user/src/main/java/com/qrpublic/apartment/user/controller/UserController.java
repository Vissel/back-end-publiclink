package com.qrpublic.apartment.user.controller;

import com.qrpublic.apartment.adapter.authentication.request.FindUserRequest;
import com.qrpublic.apartment.adapter.authentication.response.FindUserResponse;
import com.qrpublic.apartment.adapter.template.Result;
import com.qrpublic.apartment.adapter.user.request.GenerateAccountRequest;
import com.qrpublic.apartment.adapter.user.request.OwnPasswordChangeRequest;
import com.qrpublic.apartment.adapter.user.request.UserChangePasswordRequest;
import com.qrpublic.apartment.adapter.user.request.UserRegisterRequest;
import com.qrpublic.apartment.adapter.user.request.UserRemoveRequest;
import com.qrpublic.apartment.adapter.user.request.UserUserAuthRequest;
import com.qrpublic.apartment.adapter.user.response.UserChangePasswordResponse;
import com.qrpublic.apartment.adapter.user.response.UserPasswordStatusResponse;
import com.qrpublic.apartment.adapter.user.response.UserRegisterResponse;
import com.qrpublic.apartment.adapter.user.response.UserRemoveResponse;
import com.qrpublic.apartment.adapter.user.response.UserUserAuthResponse;
import com.qrpublic.apartment.user.service.UserService;
import com.qrpublic.apartment.user.service.request.ChangeOwnPasswordRequest;
import com.qrpublic.apartment.user.service.request.ChangePasswordRequest;
import com.qrpublic.apartment.user.service.request.CreateUserAuthRequest;
import com.qrpublic.apartment.user.service.request.UserCreateRequest;
import com.qrpublic.apartment.user.service.request.UserDeleteRequest;
import com.qrpublic.apartment.user.service.request.UserUpdateRequest;
import com.qrpublic.apartment.user.service.response.ChangePasswordResponse;
import com.qrpublic.apartment.user.service.response.FoundUserResponse;
import com.qrpublic.apartment.user.service.response.UserCreateResponse;
import com.qrpublic.apartment.user.service.response.UserDeleteResponse;
import com.qrpublic.apartment.user.service.response.UserUpdateResponse;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/v1/user")
public class UserController {

    @Autowired
    UserService userService;

    @PostMapping("/createUser")
    public Mono<ResponseEntity<Result<UserRegisterResponse>>> createUser(
            @Valid @RequestBody UserRegisterRequest request) {
        return userService.createUser(toUserCreateRequest(request))
                .map(result -> {
                    if (result.isSuccess()) {
                        UserRegisterResponse resp = toUserRegisterResponse(result.getData());
                        resp.setMessage("User created successfully");
                        return ResponseEntity.ok(Result.success(resp));
                    }
                    return ResponseEntity.status(result.getErrorCode())
                            .<Result<UserRegisterResponse>>body(Result.error(result.getErrorCode(), null));
                });
    }

    @PostMapping("/findByUsername")
    public Mono<ResponseEntity<FindUserResponse>> findUserByUsername(@RequestBody FindUserRequest request) {
        return userService.findByUserName(request.getUserName())
                .map(result -> {
                    if (result.isSuccess()) {
                        return ResponseEntity.ok(toFindUserResponse(result.getData()));
                    }
                    return ResponseEntity.status(result.getErrorCode()).<FindUserResponse>body(null);
                });
    }

    /**
     * Internal password-readiness read. Returns no hash or other credential
     * material; the gateway denies this path from the outside and publiclink-app
     * calls it server-to-server for seller plan lists and buyer booking checks.
     */
    @PostMapping("/passwordStatus")
    public Mono<Result<UserPasswordStatusResponse>> passwordStatus(@RequestBody FindUserRequest request) {
        return userService.passwordStatus(request.getUserName())
                .map(result -> {
                    if (result.isSuccess()) {
                        UserPasswordStatusResponse response = new UserPasswordStatusResponse();
                        response.setUserName(result.getData().getUserName());
                        response.setPasswordSet(result.getData().isPasswordSet());
                        return Result.success(response);
                    }
                    return Result.<UserPasswordStatusResponse>error(result.getErrorCode(),
                            result.getErrorMessage());
                });
    }

    @PostMapping("/changePassword")
    public Mono<ResponseEntity<Result<UserChangePasswordResponse>>> changePassword(
            @RequestBody UserChangePasswordRequest request) {
        return userService.changePassword(toChangePasswordRequest(request))
                .map(result -> {
                    if (result.isSuccess()) {
                        return ResponseEntity.ok(Result.success(toUserChangePasswordResponse(result.getData())));
                    }
                    int code = result.getErrorCode() > 0 ? result.getErrorCode() : 400;
                    return ResponseEntity.status(code)
                            .<Result<UserChangePasswordResponse>>body(Result.error(code, result.getErrorMessage()));
                });
    }

    /**
     * Own-password change for a signed-in account: the current password is
     * verified before the new one is written. This is reached server-to-server
     * only (the gateway denies it from the outside) with the username the
     * caller already proved through its JWT.
     */
    @PostMapping("/changeOwnPassword")
    public Mono<Result<UserChangePasswordResponse>> changeOwnPassword(
            @Valid @RequestBody OwnPasswordChangeRequest request) {
        ChangeOwnPasswordRequest inner = new ChangeOwnPasswordRequest();
        inner.setUserName(request.getUserName());
        inner.setCurrentEncryptedPassword(request.getCurrentEncryptedPassword());
        inner.setNewEncryptedPassword(request.getNewEncryptedPassword());

        return userService.changeOwnPassword(inner)
                .map(result -> {
                    if (result.isSuccess()) {
                        return Result.success(toUserChangePasswordResponse(result.getData()));
                    }
                    return Result.<UserChangePasswordResponse>error(result.getErrorCode(),
                            result.getErrorMessage());
                });
    }

    /**
     * Create-or-reset an account with a generated password that is never
     * returned; the setup link flow sets the real one. Used by publiclink-app
     * for yoga buyer provisioning and admin password reset.
     */
    @PostMapping("/generateAccount")
    public Mono<ResponseEntity<Result<UserRegisterResponse>>> generateAccount(
            @Valid @RequestBody GenerateAccountRequest request) {
        return userService.generateAccount(request.getUserName(), request.getFullName(), request.getRole())
                .map(result -> {
                    if (result.isSuccess()) {
                        UserRegisterResponse resp = new UserRegisterResponse();
                        resp.setUserName(result.getData().getUserName());
                        resp.setRole(result.getData().getRole());
                        resp.setMessage("Account ready; password must be set via the setup link");
                        return ResponseEntity.ok(Result.success(resp));
                    }
                    int code = result.getErrorCode() > 0 ? result.getErrorCode() : 400;
                    return ResponseEntity.status(code)
                            .<Result<UserRegisterResponse>>body(Result.error(code, result.getErrorMessage()));
                });
    }

    @PostMapping("/deleteUser")
    public Mono<ResponseEntity<Result<UserRemoveResponse>>> deleteUser(@RequestBody UserRemoveRequest request) {
        return userService.deleteUserByUsername(toUserDeleteRequest(request))
                .map(result -> {
                    if (result.isSuccess()) {
                        UserRemoveResponse resp = toUserRemoveResponse(result.getData());
                        return ResponseEntity.ok(Result.success(resp));
                    }
                    return ResponseEntity.status(result.getErrorCode())
                            .<Result<UserRemoveResponse>>body(Result.error(result.getErrorCode(), null));
                });
    }

    @PostMapping("/createUserAndUserAuth")
    public Mono<Result<UserUserAuthResponse>> createUserAndUserAuth(
            @Valid @RequestBody UserUserAuthRequest userUserAuthRequest) {
        CreateUserAuthRequest createUserAuthRequest = convertToCreateUserAuthRequest(userUserAuthRequest);
        return userService.createUserAuth(createUserAuthRequest)
                .filter(result -> result.isSuccess())
                .map(
                        createUserAuthResponse -> {
                            UserUserAuthResponse response = new UserUserAuthResponse();
                            response.setSuccess(createUserAuthResponse.isSuccess());
                            response.setErrorMessage(createUserAuthResponse.getErrorMessage());
                            response.setErrorCode(createUserAuthResponse.getErrorCode());
                            return Result.success(response);
                        });
    }

    @PutMapping("/{username}")
    public Mono<Result<UserRegisterResponse>> updateUser(
            @PathVariable String username,
            @Valid @RequestBody UserRegisterRequest request) {
        // Set username from path variable (immutable, cannot be updated via body)
        request.setUserName(username);
        return userService.updateUser(toUserUpdateRequest(request))
                .map(result -> {
                    if (result.isSuccess()) {
                        UserRegisterResponse resp = toUserRegisterResponseFromUpdate(result.getData());
                        resp.setMessage("User updated successfully");
                        return Result.success(resp);
                    }
                    return Result.<UserRegisterResponse>error(result.getErrorCode(), result.getErrorMessage());
                });
    }

    private CreateUserAuthRequest convertToCreateUserAuthRequest(@Valid UserUserAuthRequest userUserAuthRequest) {
        CreateUserAuthRequest createUserAuthRequest = new CreateUserAuthRequest();
        createUserAuthRequest.setUserName(userUserAuthRequest.getUserName());
        createUserAuthRequest.setAuthToken(userUserAuthRequest.getAuthToken());
        createUserAuthRequest.setExpire(userUserAuthRequest.getExpire());
        return createUserAuthRequest;
    }

    private UserCreateRequest toUserCreateRequest(UserRegisterRequest request) {
        UserCreateRequest r = new UserCreateRequest();
        r.setUserName(request.getUserName());
        r.setEncryptedPassword(request.getEncryptedPassword());
        r.setFullName(request.getFullName());
        r.setLink(request.getProfileLink() != null ? request.getProfileLink().toString() : null);
        r.setRole(request.getRole());
        return r;
    }

    private UserUpdateRequest toUserUpdateRequest(UserRegisterRequest request) {
        UserUpdateRequest r = new UserUpdateRequest();
        r.setUserName(request.getUserName()); // Username is required for identification but won't be updated
        r.setEncryptedPassword(request.getEncryptedPassword());
        r.setFullName(request.getFullName());
        r.setLink(request.getProfileLink() != null ? request.getProfileLink().toString() : null);
        r.setRole(request.getRole());
        return r;
    }

    private UserDeleteRequest toUserDeleteRequest(UserRemoveRequest request) {
        UserDeleteRequest r = new UserDeleteRequest();
        r.setUserId(request.getUserId());
        return r;
    }

    private UserRegisterResponse toUserRegisterResponse(UserCreateResponse data) {
        UserRegisterResponse r = new UserRegisterResponse();
        r.setUserName(data.getUserName());
        r.setLink(data.getLink());
        r.setRole(data.getRole());
        r.setPassword(data.getPassword());
        return r;
    }

    private UserRegisterResponse toUserRegisterResponseFromUpdate(UserUpdateResponse data) {
        UserRegisterResponse r = new UserRegisterResponse();
        r.setUserName(data.getUserName());
        r.setLink(data.getLink());
        r.setRole(data.getRole());
        r.setPassword(data.getPassword());
        return r;
    }

    private UserRemoveResponse toUserRemoveResponse(UserDeleteResponse data) {
        UserRemoveResponse r = new UserRemoveResponse();
        r.setUserId(data.getUserId());
        r.setDeleted(data.getDeleted());
        r.setMessage("User deleted successfully");
        return r;
    }

    private FindUserResponse toFindUserResponse(FoundUserResponse data) {
        FindUserResponse r = new FindUserResponse();
        r.setUserName(data.getUserName());
        r.setEncodedPassword(data.getEncodedPassword());
        r.setName(data.getName());
        r.setEmail(data.getEmail());
        r.setRole(data.getRole());
        // Both lists travel: the gateway builds one authority per role from
        // {@code roles}, and an older gateway that has not caught up yet still
        // reads {@code role}.
        r.setRoles(data.getRoles());
        r.setActive(data.getActive());
        r.setMustChangePassword(data.getMustChangePassword());
        return r;
    }

    private ChangePasswordRequest toChangePasswordRequest(UserChangePasswordRequest request) {
        ChangePasswordRequest r = new ChangePasswordRequest();
        r.setUserName(request.getUserName());
        r.setEncryptedPassword(request.getEncryptedPassword());
        return r;
    }

    private UserChangePasswordResponse toUserChangePasswordResponse(ChangePasswordResponse data) {
        UserChangePasswordResponse r = new UserChangePasswordResponse();
        r.setUserName(data.getUserName());
        r.setChanged(data.getChanged());
        r.setMessage(data.getMessage());
        return r;
    }
}
