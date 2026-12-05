package com.qrpublic.apartment.news.core.model;

import java.util.List;

/**
 * One numbered page of anything plus its totals.
 *
 * <p>
 * {@code totalElements} is the backend count for the whole filtered set, never
 * the size of the loaded page: the frontend's local search filters the 20 rows
 * it already has but must keep showing how many there are in total, otherwise
 * the pager would shrink while the visitor types.
 */
public record PageResult<T>(List<T> items, int page, int size, long totalElements, int totalPages) {

    public static <T> PageResult<T> of(List<T> items, int page, int size, long totalElements) {
        long pages = size <= 0 ? 0 : (totalElements + size - 1) / size;
        int totalPages = pages > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) pages;
        return new PageResult<>(items, page, size, totalElements, totalPages);
    }
}
