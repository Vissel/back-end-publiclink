package com.qrpublic.apartment.adapter.user.request;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * First half of the local admin password change: asks the user service to mail
 * a one-time code and hand back the ticket that redeems it. Reachable only from
 * the server itself (InternalOnlyWebFilter plus a gateway denyAll), so the
 * payload is just the target account.
 */
@Data
public class SuperAdminPassChangeRequest {
    @NotBlank
    private String userName;
}
