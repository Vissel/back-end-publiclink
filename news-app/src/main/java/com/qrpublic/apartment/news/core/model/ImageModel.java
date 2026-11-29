package com.qrpublic.apartment.news.core.model;

import lombok.Data;

/**
 * Validated, stored image metadata before the post row exists. Mirrors
 * comment-app's AttachmentModel plus the natural dimensions: the caller
 * stores the post first, then writes this as a news_image row, so a refused
 * upload never leaves a half post behind.
 */
@Data
public class ImageModel {
    private String fileName;
    private String mimeType;
    private long sizeBytes;
    private int widthPx;
    private int heightPx;
    private String storageKey;
}
