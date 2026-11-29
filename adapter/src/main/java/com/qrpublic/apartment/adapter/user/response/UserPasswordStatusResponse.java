package com.qrpublic.apartment.adapter.user.response;

import lombok.Data;

/**
 * Password-readiness reported by the account service. Deliberately carries no
 * password hash or credential material: callers only need to know whether the
 * account holder has chosen a password rather than still holding a generated
 * first password behind a setup ticket.
 */
@Data
public class UserPasswordStatusResponse {
    private String userName;
    private boolean passwordSet;
}
