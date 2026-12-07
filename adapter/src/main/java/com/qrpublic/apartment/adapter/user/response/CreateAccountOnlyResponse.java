package com.qrpublic.apartment.adapter.user.response;

import lombok.Data;

/**
 * Credential-free answer to a create-only provisioning call. Carries the new
 * identity so the caller can prove the account it just created (by userId)
 * rather than re-resolving by username, which a concurrent duplicate could
 * otherwise hijack. No password ever crosses the wire.
 */
@Data
public class CreateAccountOnlyResponse {
    private String userId;
    private String userName;
    private String fullName;
    private String role;
}
