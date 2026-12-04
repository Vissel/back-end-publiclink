package com.qrpublic.apartment.adapter.user.response;

import lombok.Data;

/**
 * Result of removing an identity account. Carries the deleted username back so
 * the caller can reconcile its own list without a second read.
 */
@Data
public class AccountRemoveResponse {

    private String username;

    private Boolean deleted;

    private String message;
}
