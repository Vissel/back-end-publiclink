package com.qrpublic.apartment.saleenv.request;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * Admin activation of an environment that is currently closed.
 *
 * <p>
 * The link has to be paid for again, so a plan assignment is mandatory:
 * {@code planUserCode} is one ACTIVE plan of the environment's owner, and the
 * new window must fit inside that plan (its {@code ended_date} is the payment
 * deadline and is never modified by this call).
 */
@Data
public class ActivateEnvironmentRequest {
    /** request UUID of the environment, as shown on the admin detail page. */
    @NotBlank
    private String requestUuid;

    /** ACTIVE plan assignment of the seller this link will be charged to. */
    @NotBlank
    private String planUserCode;

    /** New activation instant, epoch millis. */
    private Long startAt;

    /** How many hours the sale stays open from {@code startAt}. */
    private Integer durationHours;
}
