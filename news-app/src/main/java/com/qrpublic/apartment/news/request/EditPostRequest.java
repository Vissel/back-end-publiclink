package com.qrpublic.apartment.news.request;

import lombok.Data;

import java.util.List;

/**
 * Title/body/media edit.
 *
 * <p>
 * {@code expectedVersion} is the version the client was shown; the server
 * refuses the write when the post has moved on (409) instead of silently
 * overwriting somebody else's change or a deletion.
 *
 * <p>
 * {@code retainedMediaUuids} is the desired order of EXISTING attachments.
 * A null list (the legacy JSON shape) means "keep every attachment as it is",
 * which is what stops an older client from wiping media it knows nothing about.
 * An explicit empty list removes all of them.
 */
@Data
public class EditPostRequest {
    private String title;
    private String body;
    private Long expectedVersion;
    private List<String> retainedMediaUuids;
}
