package com.qrpublic.apartment.adapter.user.response;

import lombok.Data;

/**
 * Outcome of /resetPassword. No password material of any kind is echoed back,
 * unlike the registration response which hands a generated password to the
 * operator exactly once.
 */
@Data
public class SuperAdminResetPasswordResponse {
    private String userName;
    private boolean changed;
    private String message;
}
