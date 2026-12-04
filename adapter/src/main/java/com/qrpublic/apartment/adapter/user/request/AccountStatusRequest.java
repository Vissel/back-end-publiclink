package com.qrpublic.apartment.adapter.user.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * Activate or deactivate an account. Only {@code user_tbl.is_active} moves: the
 * password, the must-change-password flag and every role stay exactly as they
 * were, so reactivating returns the account holder to precisely where they
 * were.
 */
@Data
public class AccountStatusRequest {

    @NotBlank
    private String userName;

    @NotNull
    private Boolean active;

    @NotBlank
    private String actor;
}
