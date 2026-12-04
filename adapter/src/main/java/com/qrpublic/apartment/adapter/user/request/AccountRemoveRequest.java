package com.qrpublic.apartment.adapter.user.request;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * Delete an identity account outright. The business row in the other database
 * is
 * intentionally NOT part of this call: foreign keys from sale history point at
 * it,
 * so removing it would rewrite records that must stay explainable.
 *
 * <p>
 * Because this is the one irreversible operation in the manage API, the caller
 * that owns the guard (an admin acting through the workspace) supplies
 * {@code actor}, and the account service refuses an admin removing themselves.
 */
@Data
public class AccountRemoveRequest {

    @NotBlank
    private String userName;

    @NotBlank
    private String actor;
}
