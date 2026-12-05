package com.qrpublic.apartment.news.request;

import lombok.Data;

/**
 * Undo a soft delete.
 *
 * <p>
 * {@code deletionGeneration} is the generation the admin saw in the management
 * row; a mismatch means the post was deleted again in the meantime and the
 * restore would resurrect a different deletion. {@code expectedVersion} plays
 * the same role for concurrent edits.
 */
@Data
public class RestorePostRequest {
    private Integer deletionGeneration;
    private Long expectedVersion;
}
