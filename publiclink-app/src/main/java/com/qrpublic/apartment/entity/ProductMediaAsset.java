package com.qrpublic.apartment.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.sql.Timestamp;

/**
 * Metadata of one product image or video whose bytes live on this host's disk
 * under {@code product.upload-dir}, named by {@code storageKey}.
 * <p>
 * This is the product counterpart of {@code chat_attachment},
 * {@code comment_attachment} and {@code news_image}: the database keeps no
 * bytes, so a sale-space read never has to page a LONGTEXT through the
 * response. A {@link Picture} points here once the media is attached to a
 * product; before that the asset is merely {@code READY} - uploaded against a
 * request that may never be submitted, which is why {@code state} exists and
 * why an unbound asset is never publicly reachable.
 * <p>
 * Nothing here is deleted by a product change: file lifecycle (quotas, expiry,
 * orphan removal) belongs to the separate storage-management service, so this
 * table is append-and-attach only.
 */
@Entity
@Table(name = "product_media_asset")
@Getter
@Setter
@NoArgsConstructor
public class ProductMediaAsset {

    /** Upload state: bytes are stored but no product references them yet. */
    public static final String STATE_READY = "READY";
    /** Bound state: a picture row references this asset. */
    public static final String STATE_BOUND = "BOUND";

    @Id
    @Column(length = 36)
    private String uuid;

    /**
     * Request the upload was made against ({@code request.req_uuid}). Ownership
     * is checked against it at upload time and again at binding time, so a
     * caller can never attach somebody else's upload to their own product.
     */
    @Column(name = "request_uuid", length = 36)
    private String requestUuid;

    /** Authenticated uploader (gateway-forwarded {@code X-User-ID}). */
    @Column(name = "owner_username", length = 50)
    private String ownerUsername;

    /** Random file name under the upload directory; never the client's name. */
    @Column(name = "storage_key", nullable = false, length = 80)
    private String storageKey;

    /** IMAGE or VIDEO, from the verified bytes rather than the declared type. */
    @Column(name = "media_type", nullable = false, length = 10)
    private String mediaType;

    @Column(name = "mime_type", nullable = false, length = 64)
    private String mimeType;

    /** Original byte count, which is what the size limits are enforced on. */
    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    /** Lower-case hex SHA-256; also the entity tag of the content response. */
    @Column(length = 64)
    private String sha256;

    @Column(nullable = false, length = 10)
    private String state = STATE_READY;

    @Column(name = "created_at", nullable = false)
    private Timestamp createdAt;

    @Column(name = "bound_at")
    private Timestamp boundAt;
}
