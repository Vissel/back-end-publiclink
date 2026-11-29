package com.qrpublic.apartment.news.response;

import lombok.Data;

import java.util.List;

/**
 * One feed page: the pinned guideline band (non-empty on the first page
 * only), the sorted NEWS items and the cursor to load the next page (null at
 * the end).
 */
@Data
public class FeedResponse {
    private List<PostDTO> guidelines;
    private List<PostDTO> posts;
    private String nextCursor;
}
