package com.qrpublic.apartment.saleenv.response;

import com.qrpublic.apartment.requestmodel.BaseResponse;
import com.qrpublic.apartment.requestmodel.OrderDTO;
import com.qrpublic.apartment.requestmodel.ProductDTO;
import lombok.Data;

import java.util.List;

@Data
public class GetSaleSpaceResponse extends BaseResponse {
    /** Shareable short link path (/s/<slug>); the token URL only as a fallback. */
    private String publicLink;
    /**
     * Minted JWT of this environment. The short-link page receives it in the
     * body instead of the URL, because the order and booking writes still take
     * the token; it grants no capability the link holder did not already have.
     */
    private String linkToken;
    private String envState;
    private String createdAt;
    private String endedAt;
    private String plannedEndedAt;
    /**
     * When the sale window opens; empty for environments created before it existed.
     */
    private String plannedStartedAt;
    /**
     * True while the window has not opened yet, computed against DB time so a
     * browser clock cannot decide it. Orders are refused in this state and the
     * public page hides the order form.
     */
    private Boolean notStartedYet;
    private List<ProductDTO> listProduct;
    private List<OrderDTO> listOrder;
    private String sellerFullName;
    /**
     * Username that owns the sale link. The UI uses it to distinguish the
     * owner from another signed-in seller; display names are not identities.
     */
    private String sellerUsername;

    private Boolean isSellerView;
    private int availableAmount;

    /**
     * STANDARD or YOGA_BOOKING (from the first product). The frontend renders
     * the yoga calendar instead of the order form when YOGA_BOOKING.
     */
    private String productType;

    /**
     * Transfer account the seller (or an admin) chose to show so buyers can
     * pay; null when none is attached or the account was removed since.
     */
    private EnvTransferInfoDTO transferInfo;
}
