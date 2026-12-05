package com.qrpublic.apartment.news.response;

import lombok.Data;

import java.util.List;

/**
 * One numbered feed page plus its totals.
 *
 * <p>
 * {@code totalElements}/{@code totalPages} describe the whole live NEWS set on
 * the backend; the page's own local search never changes them. The pinned
 * guideline band rides along on page one only and is not counted in the 20.
 */
@Data
public class PostPageResponse {
    private List<PostDTO> guidelines;
    private List<PostDTO> posts;
    /** 1-based page number that was served. */
    private int page;
    private int size;
    private long totalElements;
    private int totalPages;
}
