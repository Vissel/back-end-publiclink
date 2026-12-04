package com.qrpublic.apartment.adapter.user.request;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * Admin edit of an account's own details. Deliberately narrow: no role, no
 * active flag, no password. Each of those is its own guarded operation, because
 * they carry different risk and the admin screen confirms them separately.
 *
 * <p>
 * The username is immutable and is only an identifier here.
 */
@Data
public class AccountUpdateRequest {

    @NotBlank
    private String userName;

    private String fullName;

    @NotBlank
    private String actor;
}
