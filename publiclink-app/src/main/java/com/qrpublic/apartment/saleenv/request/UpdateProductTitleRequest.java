package com.qrpublic.apartment.saleenv.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * Title-only edit for the product displayed by a seller/admin environment row.
 * The product type and every other product field are deliberately absent.
 */
@Data
public class UpdateProductTitleRequest {
    @NotNull
    @Positive
    private Long productId;

    @NotBlank
    @Size(max = 250)
    private String title;
}
