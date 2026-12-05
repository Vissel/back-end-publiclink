package com.qrpublic.apartment.news.response;

import lombok.Data;

import java.util.List;

/**
 * A generic numbered page of anything, used by the admin management endpoints
 * (moderation log, audit trail) so they all answer the same shape as the feed:
 * the rows plus backend totals. The frontend never has to guess whether "more"
 * exists from the row count alone.
 */
@Data
public class PageOf<T> {
    private List<T> items;
    private int page;
    private int size;
    private long totalElements;
    private int totalPages;

    public static <T> PageOf<T> of(List<T> items, int page, int size, long totalElements) {
        PageOf<T> result = new PageOf<>();
        result.setItems(items);
        result.setPage(page);
        result.setSize(size);
        result.setTotalElements(totalElements);
        long pages = size <= 0 ? 0 : (totalElements + size - 1) / size;
        result.setTotalPages(pages > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) pages);
        return result;
    }
}
