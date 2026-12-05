package com.qrpublic.apartment.saleenv.request;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * Admin extension of a running environment's closing time.
 *
 * <p>
 * Exactly one of {@code endAt} (absolute instant, epoch millis) or
 * {@code durationHours} (added to the current planned end) is used. The new end
 * is bounded by the payment deadline of the plan the link is charged to —
 * {@code ended_date} of that assignment — and this call never changes the plan
 * itself; the seller has to buy or extend a plan for a later deadline.
 */
@Data
public class ExtendEnvironmentRequest {
    /** request UUID of the environment. */
    @NotBlank
    private String requestUuid;

    /**
     * Plan the extended link is charged to. Optional when the environment
     * already holds a slot on one; supplying a different code moves the link to
     * that plan (its slot is spent, the previous plan's slot is returned).
     */
    private String planUserCode;

    /** Absolute new closing instant, epoch millis. */
    private Long endAt;

    /**
     * Hours added to the current planned end, used when {@code endAt} is absent.
     */
    private Integer durationHours;
}
