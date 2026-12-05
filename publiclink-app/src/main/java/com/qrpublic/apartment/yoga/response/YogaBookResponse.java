package com.qrpublic.apartment.yoga.response;

import com.qrpublic.apartment.core.model.YogaBookingModel;
import com.qrpublic.apartment.saleenv.response.EnvTransferInfoDTO;
import lombok.Data;

import java.math.BigDecimal;

/**
 * What booking creation returns to the screen that placed it.
 *
 * <p>
 * A PAYG booking is saved unpaid, so the dialog has to show the seller's
 * transfer account instead of simply closing. The anonymous confirmation
 * capability ({@code confirmToken}) travels only in this response - never in
 * a list, a URL or a log - and the client keeps it in memory until the buyer
 * either confirms the transfer or dismisses the dialog. A PLAN booking is
 * already paid, so it carries no transfer block and needs no capability.
 */
@Data
public class YogaBookResponse {

    private YogaBookingModel booking;

    /** True when the UI has to ask for a payment status (PAYG booking). */
    private boolean requiresConfirmation;

    /** The environment's attached transfer account; null when none is set. */
    private EnvTransferInfoDTO transferInfo;

    /** Drop-in price per class, when the environment prices pay-as-you-go. */
    private BigDecimal amount;

    /**
     * Single-use guest capability for the confirm endpoint. Null for an
     * authenticated buyer (ownership is proven by the JWT) and for PLAN mode.
     */
    private String confirmToken;
}
