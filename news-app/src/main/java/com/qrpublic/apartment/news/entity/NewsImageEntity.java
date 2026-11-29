package com.qrpublic.apartment.news.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.sql.Timestamp;

/**
 * Metadata of one image of a post. The bytes live on disk under
 * {@code news.upload-dir} named by {@code storageKey}; this row is what the
 * frontend collage layout is computed from (widthPx/heightPx, 0 = not
 * decodable here) and what the public download endpoint serves (the
 * unguessable uuid is the capability, since news reads are public).
 */
@Entity
@Table(name = "news_image")
@Getter
@Setter
@NoArgsConstructor
public class NewsImageEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Unguessable external id used in download URLs. */
    @Column(name = "uuid", nullable = false, length = 36, unique = true)
    private String uuid;

    @Column(name = "post_id", nullable = false)
    private Long postId;

    /** Uploader's order, 0-based; the collage renders in it. */
    @Column(name = "ordinal", nullable = false)
    private int ordinal;

    /** Sender's original name, sanitised; display only. */
    @Column(name = "file_name", nullable = false, length = 255)
    private String fileName;

    @Column(name = "mime_type", nullable = false, length = 100)
    private String mimeType;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    /** Natural pixel width at upload; 0 when not decodable server-side. */
    @Column(name = "width_px", nullable = false)
    private int widthPx;

    /** Natural pixel height at upload; 0 when not decodable server-side. */
    @Column(name = "height_px", nullable = false)
    private int heightPx;

    /** File name on disk (uuid + extension), never the user-supplied name. */
    @Column(name = "storage_key", nullable = false, length = 64)
    private String storageKey;

    @Column(name = "created_at", updatable = false)
    private Timestamp createdAt;
}
