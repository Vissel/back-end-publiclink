package com.qrpublic.apartment.product.request;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.qrpublic.apartment.product.ProductMediaValidator;
import lombok.Data;

import java.util.List;

/**
 * Product data from the frontend's combined createSaleEnvironment payload.
 * <p>
 * JSON shape:
 *
 * <pre>
 * "product": {
 *   "productName": "Widget",
 *   "description": "...",
 *   "amount": 5,
 *   "price": 100000,
 *   "images": ["data:image/png;base64,...", "data:image/jpeg;base64,..."]
 * }
 * </pre>
 */
@Data
public class CreateProductRequest {

    @JsonProperty("productName")
    private String name;

    private String description;

    @JsonProperty("totalAmount")
    private int quantity;

    private double price;

    /**
     * STANDARD (default) or YOGA_BOOKING. Chosen by the seller/admin in the
     * generate form; drives whether the public page renders the order form or
     * the yoga calendar.
     */
    @JsonProperty("productType")
    private String productType;

    /**
     * Raw base64 data URIs sent by the frontend.
     * Each string is like {@code "data:image/png;base64,iVBORw0KG..."}.
     * Convert to {@link CreateProductImageRequest} objects in the service layer.
     */
    @JsonProperty("images")
    private List<String> imageDataList;

    /**
     * The gallery in order, item by item, where an item is either an uploaded
     * file ({@code attachmentId}, from
     * {@code POST /api/v1/product-media/uploads}) or inline base64
     * ({@code data}). The reference path is what keeps a megabyte-scale video
     * out of the JSON that creates the environment.
     * <p>
     * A single ordered list rather than a second parallel array, because mixing
     * migrated media with newly uploaded files must keep the seller's gallery
     * order. When it is absent the legacy {@link #imageDataList} is used, so an
     * older client is unaffected; when it is present it wins, and the two are
     * never combined.
     */
    @JsonProperty("media")
    private List<MediaItem> media;

    /** One ordered gallery entry: an uploaded reference or inline bytes. */
    @Data
    public static class MediaItem {
        private String data;
        /** IMAGE or VIDEO hint; inferred from the bytes / stored row when omitted. */
        private String mediaType;
        private String attachmentId;
    }

    /**
     * The gallery in order, from whichever field the client used, so no caller
     * has to repeat the "new shape or legacy shape" branch. Home of that rule
     * because it is a property of this payload, not of the service reading it.
     */
    public List<MediaItem> resolvedMedia() {
        if (media != null && !media.isEmpty()) {
            return media;
        }
        if (imageDataList == null || imageDataList.isEmpty()) {
            return List.of();
        }
        return imageDataList.stream().map(data -> {
            MediaItem item = new MediaItem();
            item.setData(data);
            // The legacy field carries no metadata, so the type is taken from the
            // payload it declares rather than left for each reader to re-derive.
            item.setMediaType(ProductMediaValidator.mediaTypeOf(data));
            return item;
        }).toList();
    }
}
