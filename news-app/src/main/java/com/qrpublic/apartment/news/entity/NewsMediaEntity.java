package com.qrpublic.apartment.news.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.sql.Timestamp;

/**
 * One attachment of a post: an inline image, an inline video or a downloadable
 * file. Replaces {@code news_image} as the write path, which is why the whole
 * table is now called media — an edit may add, remove or reorder any kind.
 *
 * <p>
 * The bytes never move: {@code storageKey} is the physical file name on disk
 * and is immutable for the lifetime of the row. Removing an attachment only
 * clears {@code active}; the row and its bytes are retained so an admin
 * restore inside the 24 hour window brings the post back exactly as it was.
 * A detached row can never be fetched through the public media endpoint again.
 */
@Entity
@Table(name = "news_media")
@Getter
@Setter
@NoArgsConstructor
public class NewsMediaEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Unguessable external id used in download URLs. */
    @Column(name = "uuid", nullable = false, length = 36, unique = true)
    private String uuid;

    @Column(name = "post_id", nullable = false)
    private Long postId;

    /** IMAGE / VIDEO / FILE */
    @Column(name = "kind", nullable = false, length = 10)
    private String kind;

    /** Display order among the active attachments, 0-based. */
    @Column(name = "ordinal", nullable = false)
    private int ordinal;

    @Column(name = "file_name", nullable = false, length = 255)
    private String fileName;

    @Column(name = "mime_type", nullable = false, length = 100)
    private String mimeType;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    /** Natural pixel size for images, 0 when the format is not decodable here. */
    @Column(name = "width_px", nullable = false)
    private int widthPx;

    @Column(name = "height_px", nullable = false)
    private int heightPx;

    @Column(name = "storage_key", nullable = false, length = 64)
    private String storageKey;

    /** False once an edit removed it; the row and its bytes stay for restore. */
    @Column(name = "active", nullable = false)
    private boolean active;

    @Column(name = "detached_at")
    private Timestamp detachedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Timestamp createdAt;
}
