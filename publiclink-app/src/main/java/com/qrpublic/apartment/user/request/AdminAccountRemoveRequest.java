package com.qrpublic.apartment.user.request;

import lombok.Data;

/**
 * Remove an account's sign-in identity. The username is confirmed by the admin
 * typing it in the dialog, and the business row stays behind on purpose: sale
 * history and payment plans reference it.
 */
@Data
public class AdminAccountRemoveRequest {

    private String username;
}
