package com.qrpublic.apartment.requestmodel;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SaleEnvDTO {
    private String createdAt;
    private String endedAt;
    /**
     * Planned closing instant of the sale window (sale_environment.will_ended_at).
     */
    private String plannedEndedAt;
    /**
     * Planned opening instant; null on environments created before the window
     * feature.
     */
    private String plannedStartedAt;
    private String sellerName;
    private String sellerLink;
    /**
     * the link for seller while 1st time accessing sale environment
     */
    private String sellerAuthLink;
    /**
     * expired of seller authentication link
     */
    private Date sellerAuthLinkExpire;

    /**
     * request UUID
     */
    private String requestUUID;

    private String productName;
    private String productDescription;
    /**
     * Domain type of the first product (YOGA_BOOKING / BADMINTON_COURT /
     * STANDARD). Used by the seller's Manage page to title an environment by
     * the kind of business it sells; there is no type column on the
     * environment itself.
     */
    private String productType;
    /** ID of the first product, whose title the seller/admin lists display. */
    private Long productId;
    private String publicLink;
    private String createdBy;
    private boolean envStatus;
    private String requestId;
    private List<OrderDTO> orders;
    private BigDecimal totalPrice;
    private String currency;
    private List<PricingDTO> pricings;

    private int orderTotal;
    private int totalProductQuantity;
    private List<PictureDTO> productPictures;

    // dont have sellerAuthLink
    public SaleEnvDTO(String createdAt, String sellerName, String sellerLink, String productName, String publicLink,
            String createdBy, boolean envStatus, List<OrderDTO> orders) {
        super();
        this.createdAt = createdAt;
        this.sellerName = sellerName;
        this.sellerLink = sellerLink;
        this.productName = productName;
        this.publicLink = publicLink;
        this.createdBy = createdBy;
        this.envStatus = envStatus;
        this.orders = orders;
    }

}
