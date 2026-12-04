package com.qrpublic.apartment.user.request;

import lombok.Data;

/**
 * Admin edit of an account's details. The display name is written to the
 * identity
 * and to the business row so both agree; the email exists only on the business
 * row. Roles and activation are separate, separately-confirmed operations.
 */
@Data
public class AdminAccountUpdateRequest {

    private String username;

    private String name;

    private String email;
}
