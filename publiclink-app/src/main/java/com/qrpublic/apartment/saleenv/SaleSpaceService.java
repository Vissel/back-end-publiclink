package com.qrpublic.apartment.saleenv;

import com.qrpublic.apartment.requestmodel.UpdateProductRequest;
import com.qrpublic.apartment.saleenv.response.GetSaleSpaceResponse;
import com.qrpublic.apartment.template.model.Result;

import java.util.Map;

/**
 * Space service interface for retrieving sale space details
 * Authorization: Seller, Buyer
 */
public interface SaleSpaceService {
    Result<GetSaleSpaceResponse> getSaleSpace(String token, Map<String, Object> headers);

    /**
     * {@code referenceMedia} asks for the gallery as media URLs rather than as
     * base64 bytes, which is also what lets the read skip the LONGTEXT column
     * entirely. See the implementation for the migration-window behaviour.
     */
    Result<GetSaleSpaceResponse> getSaleSpace(String token, Map<String, Object> headers, boolean referenceMedia);

    /**
     * Short-link read: the page holds only the slug, and the token it stands
     * for is resolved server-side from {@code sale_environment}. A slug that
     * matches no environment (or an environment with no token yet) is a
     * validation failure, never a 500.
     */
    Result<GetSaleSpaceResponse> getSaleSpaceBySlug(String slug, Map<String, Object> headers,
            boolean referenceMedia);

    String getDBTimezone();

    boolean updateProduct(UpdateProductRequest request);
}
