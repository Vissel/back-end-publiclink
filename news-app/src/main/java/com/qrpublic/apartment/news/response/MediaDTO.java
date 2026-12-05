package com.qrpublic.apartment.news.response;

import lombok.Data;

/**
 * One attachment of a post on the wire.
 *
 * <p>
 * {@code url} points at the public media endpoint
 * (/news/api/v1/public/media/{uuid});
 * the unguessable uuid is the capability, exactly like the product and comment
 * attachments. {@code kind} tells the client how to render it: image grid,
 * video player, or a download row.
 */
@Data
public class MediaDTO {
    private String uuid;
    /** IMAGE / VIDEO / FILE */
    private String kind;
    private int ordinal;
    private String fileName;
    private String mimeType;
    private long sizeBytes;
    private int widthPx;
    private int heightPx;
    private String url;
}
