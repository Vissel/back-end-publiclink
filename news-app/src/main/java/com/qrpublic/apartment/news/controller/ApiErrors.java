package com.qrpublic.apartment.news.controller;

import com.qrpublic.apartment.news.exception.ApplicationException;
import com.qrpublic.apartment.news.response.ApiError;
import org.springframework.http.ResponseEntity;

/**
 * Turns every refusal into a body the browser can explain.
 *
 * <p>
 * The service template keeps the HTTP status but not the reason, so a stale
 * version, a closed delete window or a pending request would all arrive as a
 * bare "409" and the UI could only say "something went wrong". Every controller
 * therefore answers an {@link ApplicationException} with
 * {@code {code, message}}, where {@code code} is stable and translatable and
 * {@code message} carries the server's own wording.
 */
final class ApiErrors {

    private ApiErrors() {
    }

    @SuppressWarnings("unchecked")
    static <T> ResponseEntity<T> of(ApplicationException error) {
        ApiError body = new ApiError(error.getCode(), error.getErrorMessage());
        return (ResponseEntity<T>) ResponseEntity.status(error.getErrorCode()).body(body);
    }

    static <T> ResponseEntity<T> of(String code, String message, int status) {
        @SuppressWarnings("unchecked")
        ResponseEntity<T> response = (ResponseEntity<T>) ResponseEntity.status(status)
                .body(new ApiError(code, message));
        return response;
    }
}
