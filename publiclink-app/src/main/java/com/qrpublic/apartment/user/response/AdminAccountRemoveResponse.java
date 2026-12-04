package com.qrpublic.apartment.user.response;

import lombok.Data;

/**
 * Result of removing an account. Says what happened to the identity and, just
 * as
 * importantly for an admin deciding whether to click, that the business records
 * were left alone.
 */
@Data
public class AdminAccountRemoveResponse {

    private String username;

    private Boolean deleted;

    /**
     * True when a business row for this name still exists (it is deliberately
     * kept).
     */
    private Boolean businessRowRetained;

    private String message;
}
