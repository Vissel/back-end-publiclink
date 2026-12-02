package com.qrpublic.apartment.user.controller;

import com.qrpublic.apartment.adapter.template.Result;
import com.qrpublic.apartment.adapter.user.request.SuperAdminPassChangeRequest;
import com.qrpublic.apartment.adapter.user.request.SuperAdminRegisterRequest;
import com.qrpublic.apartment.adapter.user.request.SuperAdminResetPasswordRequest;
import com.qrpublic.apartment.adapter.user.request.SuperAdminResetTicketRequest;
import com.qrpublic.apartment.adapter.user.response.SuperAdminPassChangeResponse;
import com.qrpublic.apartment.adapter.user.response.SuperAdminResetPasswordResponse;
import com.qrpublic.apartment.adapter.user.response.UserRegisterResponse;
import com.qrpublic.apartment.user.service.UserService;
import com.qrpublic.apartment.user.service.response.RegisterAdminResponse;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * Server-side-only registration of admin users and first-login ticket recovery.
 *
 * The payload is username + role only; the service generates a first secure
 * password (BCrypt-stored) and returns it in plaintext exactly once, after
 * which the user is forced through the create-new-password flow on first login.
 *
 * The password-change ticket handed out at login expires after 300s. When a
 * user misses that window (or lost the first password), /resetChangeTicket
 * issues a brand-new first password and re-arms the must-change-password flag,
 * so the first-login flow can be started again from scratch.
 *
 * Access is restricted by the gateway
 * (<code>hasAnyAuthority("Admin", "Badminton_Admin")</code> on
 * <code>/api/v1/user/admin/internal/**</code>) and by InternalOnlyWebFilter,
 * which needs a
 * truthful <code>X-Real-IP</code> from nginx. The extra nginx IP allowlist
 * exists only in the
 * direct-SSL variant (publiclink-deployment: deploy/nginx/share-link.top.conf);
 * in tunnel mode
 * cloudflared connects over loopback, so an address allowlist proves nothing
 * there.
 *
 * <h2>Admin password change (two-step, emailed one-time code)</h2>
 *
 * <ol>
 * <li><code>POST /passChangeRequest</code> with a userName: the service mails a
 * 6-digit code to the configured operator mailbox and returns
 * <code>{ status, message, ticketReset, expiresInSeconds, recipient }</code>.
 * The ticket lives about 60 seconds in memory and is removed by then.</li>
 * <li><code>POST /resetPassword</code> with userName, ticketReset, otp,
 * newPassword and confirmPassword: the code is matched against the ticket and,
 * on success, the BCrypt hash is replaced. Three wrong codes kill the
 * ticket.</li>
 * </ol>
 *
 * The ticket goes to the terminal and the code to the mailbox, so neither
 * channel
 * on its own can rewrite an admin password. These two routes are additionally
 * <code>denyAll</code> at the gateway, ahead of the admin-role rule, so not
 * even
 * an Admin JWT reaches them from the internet, and InternalOnlyWebFilter
 * rejects
 * them outright if any proxy header (X-Forwarded-For, Via, CF-Connecting-IP) is
 * present - a local curl never sends one.
 */
@RestController
@RequestMapping("/api/v1/user/admin/internal")
public class SuperAdminController {

    @Autowired
    UserService userService;

    @PostMapping("/registerUser")
    public Mono<ResponseEntity<Result<UserRegisterResponse>>> registerUser(
            @Valid @RequestBody SuperAdminRegisterRequest request) {
        return userService.registerAdmin(request.getUserName(), request.getRole())
                .map(result -> {
                    if (result.isSuccess()) {
                        return ResponseEntity.ok(Result.success(toUserRegisterResponse(result.getData(),
                                "User registered successfully")));
                    }
                    int code = result.getErrorCode() > 0 ? result.getErrorCode() : 400;
                    return ResponseEntity.status(code)
                            .<Result<UserRegisterResponse>>body(Result.error(code, result.getErrorMessage()));
                });
    }

    /**
     * Recovery for an expired password-change ticket: re-issues the first
     * password and re-arms mustChangePassword, so the user goes through the
     * first-login change-password flow again. The new password is returned in
     * plaintext exactly once.
     */
    @PostMapping("/resetChangeTicket")
    public Mono<ResponseEntity<Result<UserRegisterResponse>>> resetChangeTicket(
            @Valid @RequestBody SuperAdminResetTicketRequest request) {
        return userService.resetChangeTicket(request.getUserName())
                .map(result -> {
                    if (result.isSuccess()) {
                        return ResponseEntity.ok(Result.success(toUserRegisterResponse(result.getData(),
                                "Change ticket reset successfully. New first password issued; it is returned exactly once.")));
                    }
                    int code = result.getErrorCode() > 0 ? result.getErrorCode() : 400;
                    return ResponseEntity.status(code)
                            .<Result<UserRegisterResponse>>body(Result.error(code, result.getErrorMessage()));
                });
    }

    /**
     * Step 1 of the admin password change: mail a one-time code and issue the
     * short-lived ticket that redeems it. Answers 502 when the provider refuses
     * the message, because a ticket nobody can use is worse than a clear failure.
     */
    @PostMapping("/passChangeRequest")
    public Mono<ResponseEntity<Result<SuperAdminPassChangeResponse>>> passChangeRequest(
            @Valid @RequestBody SuperAdminPassChangeRequest request) {
        return userService.requestAdminPasswordChange(request.getUserName()).map(this::toResponse);
    }

    /**
     * Step 2: redeem the ticket with the mailed code and install the new
     * password. The response echoes no password material.
     */
    @PostMapping("/resetPassword")
    public Mono<ResponseEntity<Result<SuperAdminResetPasswordResponse>>> resetPassword(
            @Valid @RequestBody SuperAdminResetPasswordRequest request) {
        return userService.resetAdminPassword(request).map(this::toResponse);
    }

    /** Same status mapping the sibling endpoints do, lifted out for reuse. */
    private <T> ResponseEntity<Result<T>> toResponse(Result<T> result) {
        if (result.isSuccess()) {
            return ResponseEntity.ok(result);
        }
        int code = result.getErrorCode() > 0 ? result.getErrorCode() : 400;
        return ResponseEntity.status(code).<Result<T>>body(Result.error(code, result.getErrorMessage()));
    }

    private UserRegisterResponse toUserRegisterResponse(RegisterAdminResponse data, String message) {
        UserRegisterResponse response = new UserRegisterResponse();
        response.setUserName(data.getUserName());
        response.setPassword(data.getPassword()); // plaintext: returned exactly once
        response.setRole(data.getRole());
        response.setMessage(message);
        return response;
    }
}
