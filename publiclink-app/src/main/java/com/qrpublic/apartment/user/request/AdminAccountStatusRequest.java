package com.qrpublic.apartment.user.request;

import lombok.Data;

/**
 * Activate or deactivate an account. Nothing else about the account moves:
 * roles, password and the must-change-password flag stay as they were.
 */
@Data
public class AdminAccountStatusRequest {

    private String username;

    private Boolean active;
}
