package com.qrpublic.apartment.news.core.model;

import lombok.Data;

/**
 * One active attachment of a post, ready for the response DTO.
 *
 * <p>
 * Width/height are the natural pixel dimensions captured at upload (0 for
 * non-images and for image formats this JVM cannot decode, e.g. WebP without a
 * plugin); the frontend collage layout is computed from them and falls back to
 * a default cell when they are 0.
 */
@Data
public class MediaView {
    private String uuid;
    private MediaKind kind;
    /** Display order among the post's active attachments, 0-based. */
    private int ordinal;
    private String fileName;
    private String mimeType;
    private long sizeBytes;
    private int widthPx;
    private int heightPx;
}
