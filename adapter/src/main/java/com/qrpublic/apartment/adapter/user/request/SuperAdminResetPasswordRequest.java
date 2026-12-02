package com.qrpublic.apartment.adapter.user.request;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * Second half of the local admin password change: redeems the ticket issued by
 * /passChangeRequest with the code that arrived by email. The ticket travels
 * only in the terminal and the code only in the mailbox, so neither channel on
 * its own can rewrite a password.
 *
 * The new password is plaintext on purpose: this endpoint is loopback-only, and
 * the surrounding guards (bind address, InternalOnlyWebFilter, gateway denyAll)
 * keep it off the network.
 */
@Data
public class SuperAdminResetPasswordRequest {
    @NotBlank
    private String userName;

    @NotBlank
    private String ticketReset;

    @NotBlank
    private String otp;

    @NotBlank
    private String newPassword;

    @NotBlank
    private String confirmPassword;
}
