package com.qrpublic.apartment.news.core.model;

import lombok.Data;

/**
 * Validated, stored attachment metadata before the post row exists.
 *
 * <p>
 * Same shape for all three kinds: the image-only fields (dimensions) simply
 * stay 0 for videos and documents. The caller stores the post first, then
 * writes a news_media row, so a refused upload never leaves a half post behind.
 */
@Data
public class MediaModel {
    private MediaKind kind;
    private String fileName;
    private String mimeType;
    private long sizeBytes;
    private int widthPx;
    private int heightPx;
    private String storageKey;
}
