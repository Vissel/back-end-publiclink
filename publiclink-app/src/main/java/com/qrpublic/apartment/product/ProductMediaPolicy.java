package com.qrpublic.apartment.product;

import com.qrpublic.apartment.exception.ApplicationException;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * What may become product media, and where its bytes live.
 * <p>
 * The byte-size and count limits are the ones {@link ProductMediaValidator} has
 * always enforced for inline base64 payloads, so moving a file to disk must not
 * quietly change what a seller is allowed to upload. What this adds on top is
 * the rule the inline path never had: the bytes must PROVE the media type they
 * claim. A renamed executable used to be refused only because its declared MIME
 * type was on an allow-list, which is a client-supplied value; here the magic
 * bytes are checked before anything is written, the same way chat-app,
 * comment-app and news-app gate their uploads.
 */
@Slf4j
@Getter
@Component
public class ProductMediaPolicy {

    /** Allowed uploads per product, shared with the inline validator. */
    public static final int MAX_ATTACHMENTS = ProductMediaValidator.MAX_ATTACHMENTS;
    private static final Map<String, String> IMAGE_MIME_TO_EXTENSION = Map.of(
            "image/png", "png",
            "image/jpeg", "jpg",
            "image/webp", "webp",
            "image/gif", "gif");
    private static final Map<String, String> VIDEO_MIME_TO_EXTENSION = Map.of(
            "video/mp4", "mp4",
            "video/webm", "webm",
            "video/quicktime", "mov");
    private static final Map<String, String> EXTENSION_TO_VIDEO_MIME = Map.of(
            "mp4", "video/mp4",
            "m4v", "video/mp4",
            "webm", "video/webm",
            "mov", "video/quicktime");
    private static final Set<String> IMAGE_MIMES = IMAGE_MIME_TO_EXTENSION.keySet();
    /**
     * The one signature that needs a hint to name precisely: an ISO base-media
     * file.
     */
    private static final String BASE_MEDIA_MIME = "video/mp4";
    private static final Set<String> BASE_MEDIA_MIMES = Set.of("video/mp4", "video/quicktime");
    /** Byte size of the head window the signatures are read from. */
    static final int SNIFF_BYTES = 32;

    /**
     * Persistent root for product media bytes. Falls back to the JVM temp
     * directory when unset (development), exactly like the chat, comment and
     * news upload directories - but a temp root is emptied by a reboot while the
     * asset rows survive, so the deployment scripts refuse an empty value.
     */
    @Value("${product.upload-dir:${PUBLICLINK_UPLOAD_DIR:}}")
    private String configuredUploadDir;

    @Value("${product.max-image-bytes:" + ProductMediaValidator.MAX_IMAGE_BYTES + "}")
    private long maxImageBytes;

    @Value("${product.max-video-bytes:" + ProductMediaValidator.MAX_VIDEO_BYTES + "}")
    private long maxVideoBytes;

    @Value("${product.max-attachments:" + MAX_ATTACHMENTS + "}")
    private int maxAttachments;

    /** The largest single file the service will accept: one video. */
    public long maxUploadBytes() {
        return maxVideoBytes;
    }

    public long maxBytesFor(String mediaType) {
        return ProductMediaValidator.VIDEO.equals(mediaType) ? maxVideoBytes : maxImageBytes;
    }

    /**
     * The media type of an upload, proved by its BYTES. A declared MIME and the
     * file name are consulted only where the signature itself is ambiguous - an
     * ISO base-media container is mp4 or quicktime - and never to leave the family
     * the bytes established. That is the rule the inline path never had: there the
     * client's own data URI was the only evidence of type, so a renamed executable
     * was refused only if its declared MIME type happened to be off the allow-list.
     */
    public MediaKind classify(byte[] head, String fileName, String declaredContentType) {
        String mimeBySignature = mimeTypeOf(head);
        if (mimeBySignature == null) {
            throw new ApplicationException(
                    "The uploaded file is not a supported image or video.", 415);
        }
        String mediaType = IMAGE_MIMES.contains(mimeBySignature)
                ? ProductMediaValidator.IMAGE
                : ProductMediaValidator.VIDEO;
        if (BASE_MEDIA_MIME.equals(mimeBySignature)) {
            mimeBySignature = refineBaseMediaMime(declaredContentType, extensionOf(fileName));
        }
        return new MediaKind(mediaType, mimeBySignature, extensionOfMime(mediaType, mimeBySignature));
    }

    /**
     * Size check on the ORIGINAL bytes, so a base64 payload's inflation is never
     * counted as file size.
     */
    public void requireSize(String mediaType, long bytes) {
        if (bytes <= 0) {
            throw new ApplicationException("The uploaded file is empty.", 400);
        }
        long limit = maxBytesFor(mediaType);
        if (bytes > limit) {
            throw new ApplicationException("The file is larger than the " + humanLimit(limit) + " limit.", 413);
        }
    }

    /** Decimal megabytes, so 1,000,000 bytes reads as "1 MB" and not "0 MB". */
    public static String humanLimit(long bytes) {
        double mb = bytes / 1_000_000.0;
        return mb == Math.floor(mb) ? (long) mb + " MB" : String.format("%.1f MB", mb);
    }

    /**
     * The format proved by the leading bytes, or null when they match nothing
     * supported - including an executable renamed to {@code .png}. Used on its own
     * by the backfill, whose rows carry no declared MIME type at all.
     */
    public static String mimeTypeOf(byte[] head) {
        if (head == null || head.length == 0) {
            return null;
        }
        if (startsWith(head, 0x89, 0x50, 0x4E, 0x47)) {
            return "image/png";
        }
        if (startsWith(head, 0xFF, 0xD8, 0xFF)) {
            return "image/jpeg";
        }
        if (startsWithAscii(head, "GIF8")) {
            return "image/gif";
        }
        if (startsWithAscii(head, "RIFF") && containsAsciiAt(head, 8, "WEBP")) {
            return "image/webp";
        }
        if (startsWith(head, 0x1A, 0x45, 0xDF, 0xA3)) {
            return "video/webm";
        }
        if (containsAsciiAt(head, 4, "ftyp")) {
            // An ISO base-media container: quicktime identifies itself at offset 8.
            return containsAsciiAt(head, 8, "qt  ") ? "video/quicktime" : "video/mp4";
        }
        return null;
    }

    /**
     * mp4 and quicktime share the {@code ftyp} container, so where the client named
     * the file or declared a type, that hint picks between those two. Anything
     * outside the family - a {@code .webm} name on an mp4 body, an
     * {@code image/png}
     * declaration - is ignored rather than trusted, because the bytes already
     * settled the question the hint is allowed to answer.
     */
    private static String refineBaseMediaMime(String declaredContentType, String extension) {
        String declared = declaredContentType == null ? null
                : declaredContentType.toLowerCase(Locale.ROOT).split(";")[0].trim();
        if (declared != null && BASE_MEDIA_MIMES.contains(declared)) {
            return declared;
        }
        String byExtension = extension == null ? null : EXTENSION_TO_VIDEO_MIME.get(extension);
        return byExtension != null && BASE_MEDIA_MIMES.contains(byExtension) ? byExtension : BASE_MEDIA_MIME;
    }

    private static String extensionOfMime(String kind, String mime) {
        Map<String, String> byMime = ProductMediaValidator.VIDEO.equals(kind)
                ? VIDEO_MIME_TO_EXTENSION
                : IMAGE_MIME_TO_EXTENSION;
        String extension = byMime.get(mime);
        return extension == null ? (ProductMediaValidator.VIDEO.equals(kind) ? "mp4" : "png") : extension;
    }

    private static String extensionOf(String fileName) {
        if (fileName == null) {
            return null;
        }
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) {
            return null;
        }
        return fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static boolean startsWith(byte[] bytes, int... signature) {
        if (bytes.length < signature.length) {
            return false;
        }
        for (int i = 0; i < signature.length; i++) {
            if ((bytes[i] & 0xFF) != signature[i]) {
                return false;
            }
        }
        return true;
    }

    private static boolean startsWithAscii(byte[] bytes, String prefix) {
        return containsAsciiAt(bytes, 0, prefix);
    }

    private static boolean containsAsciiAt(byte[] bytes, int offset, String text) {
        if (bytes.length < offset + text.length()) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            if (bytes[offset + i] != (byte) text.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    /** Media type, MIME type and the extension to store the file under. */
    public record MediaKind(String mediaType, String mimeType, String extension) {
    }
}
