package com.qrpublic.apartment.core.model;

import lombok.Data;

import java.math.BigDecimal;
import java.util.Date;
import java.util.List;

@Data
public class SaleEnvironmentModel {
    /**
     * request UUID
     */
    private String requestUUID;

    private String createdAt;
    private String plannedEndedAt;
    /**
     * Planned opening instant; empty on environments created before the window
     * feature.
     */
    private String plannedStartedAt;

    private SellerModel seller;

    /**
     * Username of whoever generated the link, resolved from the request: the
     * recorded creator when there is one, else the legacy {@code created_by}
     * display name, else null (rows predating changeset 043).
     */
    private String createdBy;

    private List<ProductModel> products;
    private List<OrderModel> orders;

    private String publicLink;
    private Date linkCreatedAt;
    private Date linkEndedAt;

    private EnvStateEnum envState;

    private BigDecimal totalPrice;
    private String currency;
}
