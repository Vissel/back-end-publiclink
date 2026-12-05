package com.qrpublic.apartment.requestmodel;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Picture payload for the seller product-update flow. Images are stored as
 * base64 data; unlike {@link PictureDTO} there is no link field, because the
 * application never writes a URL and the update flow must not carry one.
 */
@Getter
@Setter
@NoArgsConstructor
public class ProductPictureRequest {

    private String title;

    private String data;

    /** Optional IMAGE/VIDEO hint; inferred from the data URI when omitted. */
    private String mediaType;

    /**
     * uuid of an asset uploaded to {@code /api/v1/product-media/uploads}, the
     * alternative to sending {@link #data}: the bytes then already live on the
     * server and only the reference travels. Takes precedence over {@code data}
     * when both are present, so a client resending what it received cannot
     * re-inline media that was moved to disk.
     */
    private String attachmentId;

    public ProductPictureRequest(String title, String data) {
        this(title, data, null, null);
    }

    public ProductPictureRequest(String title, String data, String mediaType) {
        this(title, data, mediaType, null);
    }

    public ProductPictureRequest(String title, String data, String mediaType, String attachmentId) {
        this.title = title;
        this.data = data;
        this.mediaType = mediaType;
        this.attachmentId = attachmentId;
    }
}
