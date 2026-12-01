package com.qrpublic.apartment.requestmodel;

import lombok.Getter;
import lombok.Setter;
import lombok.NoArgsConstructor;
import lombok.AllArgsConstructor;

import java.util.List;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class UpdateProductRequest {

    private String token;
    private Long productId;
    private String productName;
    private String description;
    private int amount;
    private String unit;
    private Double price;
    private int totalAmount;
    private List<ProductPictureRequest> listPicProMap;
}
