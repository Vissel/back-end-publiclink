package com.qrpublic.apartment.news.response;

import lombok.Data;

/**
 * One post image on the wire. widthPx/heightPx are the natural dimensions
 * captured at upload (0 = not decodable server-side); the frontend collage
 * layout is computed from them, which is why they travel even though the
 * bytes render at any size.
 */
@Data
public class PostImageDTO {
    private String uuid;
    private int ordinal;
    private String fileName;
    private String mimeType;
    private long sizeBytes;
    private int widthPx;
    private int heightPx;
    /**
     * Public bytes path relative to the gateway (/news is this service's
     * namespace).
     */
    private String url;
}
