package com.qrpublic.apartment.user.controller;

import com.qrpublic.apartment.adapter.template.Result;
import com.qrpublic.apartment.adapter.user.request.AccountListRequest;
import com.qrpublic.apartment.adapter.user.request.AccountRemoveRequest;
import com.qrpublic.apartment.adapter.user.request.AccountStatusRequest;
import com.qrpublic.apartment.adapter.user.request.AccountUpdateRequest;
import com.qrpublic.apartment.adapter.user.request.CreateAccountOnlyRequest;
import com.qrpublic.apartment.adapter.user.request.RoleChangeRequest;
import com.qrpublic.apartment.adapter.user.response.AccountDTO;
import com.qrpublic.apartment.adapter.user.response.AccountPageResponse;
import com.qrpublic.apartment.adapter.user.response.AccountRemoveResponse;
import com.qrpublic.apartment.adapter.user.response.CreateAccountOnlyResponse;
import com.qrpublic.apartment.user.service.AccountManageService;
import com.qrpublic.apartment.user.service.UserService;
import com.qrpublic.apartment.user.service.response.UserCreateResponse;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Account administration reads and writes for the admin user-management screen.
 *
 * <p>
 * <b>Not browser-facing.</b> The gateway answers {@code denyAll} on
 * {@code /api/v1/user/manage/**}, matched BEFORE its generic
 * {@code /api/v1/user/**} permit-all, and publiclink-app reaches this service
 * server-to-server. That fencing matters because the rest of this controller's
 * namespace is wide open: {@code /api/v1/user/**} needs no token at all, so an
 * unprotected role-grant endpoint here would let anyone make themselves an
 * administrator. The workspace route a browser calls is
 * {@code /publiclink/admin/v1/userManage/**}, which the gateway restricts to
 * the
 * admin authorities and which forwards the caller's own identity as the actor.
 *
 * <p>
 * Each method maps a business refusal onto the response status the same way
 * {@link UserController} does, so a caller can branch on 403/409 instead of
 * matching on message text.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/user/manage")
public class UserManageController {

    @Autowired
    private AccountManageService accountManageService;

    @Autowired
    private UserService userService;

    /**
     * Create-only provisioning for the yoga buyer-plan NEW branch. Reached only
     * server-to-server (this whole namespace is gateway-denied), it refuses a
     * taken username rather than resetting it, so a seller explicitly creating a
     * new buyer can never overwrite an existing identity. The generated password
     * is not returned; the caller delivers the setup link.
     */
    @PostMapping("/createAccountOnly")
    public Mono<ResponseEntity<Result<CreateAccountOnlyResponse>>> createAccountOnly(
            @Valid @RequestBody CreateAccountOnlyRequest request) {
        return userService.createAccountOnly(request.getUserName(), request.getFullName(), request.getRole())
                .map(result -> {
                    if (result.isSuccess()) {
                        return ok(Result.success(toCreateAccountOnlyResponse(result.getData())));
                    }
                    return ok(Result.<CreateAccountOnlyResponse>error(result.getErrorCode(),
                            result.getErrorMessage()));
                });
    }

    private CreateAccountOnlyResponse toCreateAccountOnlyResponse(UserCreateResponse data) {
        CreateAccountOnlyResponse response = new CreateAccountOnlyResponse();
        response.setUserId(data.getUserId());
        response.setUserName(data.getUserName());
        response.setFullName(data.getFullName());
        response.setRole(data.getRole());
        return response;
    }

    @PostMapping("/list")
    public Mono<ResponseEntity<Result<AccountPageResponse>>> list(@RequestBody AccountListRequest request) {
        return Mono.fromCallable(() -> accountManageService.list(request))
                .subscribeOn(Schedulers.boundedElastic())
                .map(this::ok);
    }

    @PostMapping("/roles/add")
    public Mono<ResponseEntity<Result<AccountDTO>>> addRole(@Valid @RequestBody RoleChangeRequest request) {
        return Mono.fromCallable(() -> accountManageService.addRole(request))
                .subscribeOn(Schedulers.boundedElastic())
                .map(this::ok);
    }

    @PostMapping("/roles/revoke")
    public Mono<ResponseEntity<Result<AccountDTO>>> revokeRole(@Valid @RequestBody RoleChangeRequest request) {
        return Mono.fromCallable(() -> accountManageService.revokeRole(request))
                .subscribeOn(Schedulers.boundedElastic())
                .map(this::ok);
    }

    @PostMapping("/status")
    public Mono<ResponseEntity<Result<AccountDTO>>> setStatus(@Valid @RequestBody AccountStatusRequest request) {
        return Mono.fromCallable(() -> accountManageService.setActive(request))
                .subscribeOn(Schedulers.boundedElastic())
                .map(this::ok);
    }

    @PostMapping("/update")
    public Mono<ResponseEntity<Result<AccountDTO>>> update(@Valid @RequestBody AccountUpdateRequest request) {
        return Mono.fromCallable(() -> accountManageService.update(request))
                .subscribeOn(Schedulers.boundedElastic())
                .map(this::ok);
    }

    @PostMapping("/remove")
    public Mono<ResponseEntity<Result<AccountRemoveResponse>>> remove(
            @Valid @RequestBody AccountRemoveRequest request) {
        return Mono.fromCallable(() -> accountManageService.remove(request))
                .subscribeOn(Schedulers.boundedElastic())
                .map(this::ok);
    }

    /**
     * Success is 200 with the payload; a refusal keeps its own status and repeats
     * it inside the body, because the caller reads {@code Result} either way.
     */
    private <T> ResponseEntity<Result<T>> ok(Result<T> result) {
        if (result.isSuccess()) {
            return ResponseEntity.ok(result);
        }
        int status = result.getErrorCode() > 0 ? result.getErrorCode() : 400;
        return ResponseEntity.status(status).body(result);
    }
}
