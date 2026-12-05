package com.qrpublic.apartment.news.response;

import lombok.Data;

import java.util.List;

/**
 * One feed page: the pinned guideline band (non-empty on the first page
 * only), the sorted NEWS items and the cursor to load the next page (null at
 * the end).
 *
 * <p>
 * {@code nextCursor} is still populated for the legacy keyset callers
 * (old bundles, the transitional {@code cursor}/{@code limit} request shape).
 * The numbered shape is {@link PostPageResponse}; this type keeps its name and
 * fields so no existing reader breaks.
 */
@Data
public class FeedResponse {
    private List<PostDTO> guidelines;
    private List<PostDTO> posts;
    private String nextCursor;
    /** 1-based page number; 1 in legacy cursor mode. */
    private int page = 1;
    /** 20 in numbered mode; the requested limit in legacy mode. */
    private int size;
    private long totalElements;
    private int totalPages;
}
