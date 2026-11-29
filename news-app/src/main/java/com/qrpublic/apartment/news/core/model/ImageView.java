package com.qrpublic.apartment.news.core.model;

import lombok.Data;

/**
 * One stored image of a post, ready for the response DTO. widthPx/heightPx
 * are the natural pixel dimensions captured at upload (0 when the format
 * cannot be decoded here, e.g. WebP without an ImageIO reader); the frontend
 * collage layout is computed from them.
 */
@Data
public class ImageView {
    private String uuid;
    /** Uploader's order, 0-based; the collage renders in it. */
    private int ordinal;
    private String fileName;
    private String mimeType;
    private long sizeBytes;
    private int widthPx;
    private int heightPx;
}
