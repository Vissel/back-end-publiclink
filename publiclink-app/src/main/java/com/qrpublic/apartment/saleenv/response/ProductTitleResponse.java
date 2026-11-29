package com.qrpublic.apartment.saleenv.response;

import lombok.Builder;
import lombok.Data;

/** The saved title, returned so the row can update without a full reload. */
@Data
@Builder
public class ProductTitleResponse {
    private Long productId;
    private String productName;
}
