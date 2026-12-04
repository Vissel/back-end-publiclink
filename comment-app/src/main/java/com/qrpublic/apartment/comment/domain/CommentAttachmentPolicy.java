package com.qrpublic.apartment.comment.domain;

import com.qrpublic.apartment.comment.exception.CommentAttachmentException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * The single source of truth for comment attachment limits, shared by the
 * streaming controller edge, the service pre-check and the domain, so a direct
 * domain caller can never bypass what the HTTP layer enforces: at most
 * {@code comment.max-attachments} files whose COMBINED raw size stays under
 * {@code comment.max-total-file-bytes} (multipart framing excluded).
 *
 * Limits are hard product rules, not knobs: production runs on the defaults.
 */
@Component
public class CommentAttachmentPolicy {

    public static final String COUNT_EXCEEDED = "COMMENT_ATTACHMENT_COUNT_EXCEEDED";
    public static final String BYTES_EXCEEDED = "COMMENT_ATTACHMENT_BYTES_EXCEEDED";
    public static final String PART_COUNT_EXCEEDED = "COMMENT_PART_COUNT_EXCEEDED";
    public static final String METADATA_TOO_LARGE = "COMMENT_METADATA_TOO_LARGE";
    public static final String MALFORMED = "COMMENT_MULTIPART_MALFORMED";

    private final int maxAttachments;
    private final long maxTotalFileBytes;
    private final long maxMetadataBytes;
    private final int maxTotalParts;

    public CommentAttachmentPolicy(
            @Value("${comment.max-attachments:3}") int maxAttachments,
            @Value("${comment.max-total-file-bytes:1000000}") long maxTotalFileBytes,
            @Value("${comment.max-metadata-bytes:65536}") long maxMetadataBytes,
            @Value("${comment.max-total-parts:8}") int maxTotalParts) {
        this.maxAttachments = maxAttachments;
        this.maxTotalFileBytes = maxTotalFileBytes;
        this.maxMetadataBytes = maxMetadataBytes;
        this.maxTotalParts = maxTotalParts;
    }

    public int getMaxAttachments() {
        return maxAttachments;
    }

    public long getMaxTotalFileBytes() {
        return maxTotalFileBytes;
    }

    public long getMaxMetadataBytes() {
        return maxMetadataBytes;
    }

    public int getMaxTotalParts() {
        return maxTotalParts;
    }

    /** Re-checks an already collected upload list; used before any file write. */
    public void validateAggregate(List<CommentUploadPayload> uploads) {
        if (uploads == null || uploads.isEmpty()) {
            return;
        }
        if (uploads.size() > maxAttachments) {
            throw countExceeded();
        }
        long total = 0L;
        for (CommentUploadPayload upload : uploads) {
            if (upload == null || upload.bytes() == null || upload.bytes().length == 0) {
                throw malformed();
            }
            total += upload.bytes().length;
        }
        if (total > maxTotalFileBytes) {
            throw bytesExceeded();
        }
    }

    public CommentAttachmentException countExceeded() {
        return new CommentAttachmentException(COUNT_EXCEEDED,
                "At most " + maxAttachments + " attachments per comment.", 400);
    }

    public CommentAttachmentException bytesExceeded() {
        return new CommentAttachmentException(BYTES_EXCEEDED,
                "Comment attachments together must stay under " + humanLimit(maxTotalFileBytes) + ".", 413);
    }

    public CommentAttachmentException partCountExceeded() {
        return new CommentAttachmentException(PART_COUNT_EXCEEDED,
                "Too many multipart parts in the request.", 400);
    }

    public CommentAttachmentException metadataTooLarge() {
        return new CommentAttachmentException(METADATA_TOO_LARGE,
                "Comment text and metadata are too large.", 400);
    }

    public CommentAttachmentException malformed() {
        return new CommentAttachmentException(MALFORMED,
                "The upload request is malformed.", 400);
    }

    /**
     * Decimal display ("1 MB" for 1 000 000), never the 0 MB a binary floor gives.
     */
    public static String humanLimit(long bytes) {
        double mb = bytes / 1_000_000.0;
        return mb == Math.floor(mb) ? ((long) mb) + " MB" : String.format("%.1f MB", mb);
    }
}
