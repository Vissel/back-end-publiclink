package com.qrpublic.apartment.product;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Server-side limits and type checks for product images and videos.
 * Validation always uses the decoded byte length, never the base64 string
 * length.
 */
public final class ProductMediaValidator {

    public static final String IMAGE = "IMAGE";
    public static final String VIDEO = "VIDEO";
    public static final int MAX_ATTACHMENTS = 6;
    public static final int MAX_IMAGE_BYTES = 1_500_000;
    public static final int MAX_VIDEO_BYTES = 5_000_000;

    private static final Set<String> IMAGE_MIME_TYPES = Set.of(
            "image/jpeg", "image/png", "image/webp", "image/gif");
    private static final Set<String> VIDEO_MIME_TYPES = Set.of(
            "video/mp4", "video/webm", "video/quicktime");

    private ProductMediaValidator() {
    }

    public static List<NormalizedMedia> validate(List<String> dataUris) {
        return validate(dataUris, null);
    }

    public static List<NormalizedMedia> validate(List<String> dataUris, List<String> declaredMediaTypes) {
        if (dataUris == null || dataUris.isEmpty()) {
            return List.of();
        }
        if (dataUris.size() > MAX_ATTACHMENTS) {
            throw new IllegalArgumentException("A product can have at most 6 attachments in total.");
        }
        if (declaredMediaTypes != null && declaredMediaTypes.size() != dataUris.size()) {
            throw new IllegalArgumentException("Attachment mediaType metadata must match the attachment count.");
        }

        List<NormalizedMedia> result = new ArrayList<>(dataUris.size());
        int videoCount = 0;
        for (int i = 0; i < dataUris.size(); i++) {
            String data = dataUris.get(i);
            String declaredType = declaredMediaTypes == null ? null : declaredMediaTypes.get(i);
            NormalizedMedia media = parse(data, declaredType, i + 1);
            if (VIDEO.equals(media.mediaType()) && ++videoCount > 1) {
                throw new IllegalArgumentException("A product can have at most 1 video attachment.");
            }
            result.add(media);
        }
        return List.copyOf(result);
    }

    private static NormalizedMedia parse(String data, String declaredType, int position) {
        if (data == null || data.isBlank()) {
            throw new IllegalArgumentException("Attachment " + position + " cannot be blank.");
        }
        String payload = data.trim();
        String mimeType = null;
        if (payload.regionMatches(true, 0, "data:", 0, 5)) {
            int comma = payload.indexOf(',');
            if (comma < 0) {
                throw new IllegalArgumentException("Attachment " + position + " has an invalid data URI.");
            }
            String header = payload.substring(5, comma);
            int mimeSeparator = header.indexOf(';');
            mimeType = (mimeSeparator < 0 ? header : header.substring(0, mimeSeparator))
                    .toLowerCase(Locale.ROOT);
            if (!header.toLowerCase(Locale.ROOT).endsWith(";base64")) {
                throw new IllegalArgumentException("Attachment " + position + " must use base64 encoding.");
            }
            payload = payload.substring(comma + 1);
        }

        String mediaType = normalizeDeclaredType(declaredType);
        if (mediaType == null) {
            if (mimeType == null) {
                // Backward-compatible raw image payloads, but never raw video.
                mediaType = IMAGE;
            } else if (IMAGE_MIME_TYPES.contains(mimeType)) {
                mediaType = IMAGE;
            } else if (VIDEO_MIME_TYPES.contains(mimeType)) {
                mediaType = VIDEO;
            } else {
                throw new IllegalArgumentException("Attachment " + position + " has an unsupported MIME type.");
            }
        }
        if (mimeType == null) {
            mimeType = IMAGE.equals(mediaType) ? "image/png" : null;
        }
        boolean supported = IMAGE.equals(mediaType)
                ? IMAGE_MIME_TYPES.contains(mimeType)
                : VIDEO_MIME_TYPES.contains(mimeType);
        if (!supported) {
            throw new IllegalArgumentException("Attachment " + position
                    + " has an unsupported or mismatched media type.");
        }

        final byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(payload);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Attachment " + position + " contains invalid base64 data.", e);
        }
        int maxBytes = IMAGE.equals(mediaType) ? MAX_IMAGE_BYTES : MAX_VIDEO_BYTES;
        if (bytes.length > maxBytes) {
            throw new IllegalArgumentException("Attachment " + position + " exceeds the "
                    + (IMAGE.equals(mediaType) ? "1.5 MB image" : "5 MB video") + " limit.");
        }
        return new NormalizedMedia(data, mediaType, mimeType);
    }

    private static String normalizeDeclaredType(String declaredType) {
        if (declaredType == null || declaredType.isBlank()) {
            return null;
        }
        String normalized = declaredType.trim().toUpperCase(Locale.ROOT);
        if (!IMAGE.equals(normalized) && !VIDEO.equals(normalized)) {
            throw new IllegalArgumentException("mediaType must be IMAGE or VIDEO.");
        }
        return normalized;
    }

    /**
     * The type a data URI declares, without validating it: {@link #validate}
     * stays the place that rejects an unsupported or mismatched MIME type. This
     * exists so a caller can label media it is only passing along - the legacy
     * inline list, for instance, whose items arrive without a mediaType.
     *
     * @return IMAGE, VIDEO, or null when the payload says nothing readable
     */
    public static String mediaTypeOf(String data) {
        if (data == null || !data.regionMatches(true, 0, "data:", 0, 5)) {
            return null;
        }
        int comma = data.indexOf(',');
        if (comma < 0) {
            return null;
        }
        String header = data.substring(5, comma).toLowerCase(Locale.ROOT);
        int separator = header.indexOf(';');
        String mimeType = separator < 0 ? header : header.substring(0, separator);
        if (mimeType.startsWith("video/")) {
            return VIDEO;
        }
        return mimeType.startsWith("image/") ? IMAGE : null;
    }

    public record NormalizedMedia(String data, String mediaType, String mimeType) {
    }
}
