package com.qrpublic.apartment.saleenv.request;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * Admin deactivation of a running environment.
 *
 * <p>
 * {@code endAt} lets the admin choose: blank or in the past closes the sale
 * immediately (which stamps {@code ended_at} and returns the plan slot), a
 * future instant only moves the planned end and leaves the daily scheduler to
 * close it.
 */
@Data
public class DeactivateEnvironmentRequest {
    /** request UUID of the environment. */
    @NotBlank
    private String requestUuid;

    /** Closing instant, epoch millis; null or past means "close now". */
    private Long endAt;
}
