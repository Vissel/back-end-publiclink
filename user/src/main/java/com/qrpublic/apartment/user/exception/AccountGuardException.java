package com.qrpublic.apartment.user.exception;

import lombok.Getter;

/**
 * A refused account mutation: an unknown role, an admin editing their own
 * account, or the last administrator being removed.
 *
 * <p>
 * Carries an HTTP-ish code so the manage controller can answer with the same
 * {@code ResponseEntity<Result<T>>} shape the rest of this service uses, and so
 * a
 * server-to-server caller can tell "your rule refused this" (read the message)
 * from "the request was malformed" without parsing prose.
 */
@Getter
public class AccountGuardException extends RuntimeException {

    private final int code;

    public AccountGuardException(int code, String message) {
        super(message);
        this.code = code;
    }
}
