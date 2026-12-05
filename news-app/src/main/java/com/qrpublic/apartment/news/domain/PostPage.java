package com.qrpublic.apartment.news.domain;

import com.qrpublic.apartment.news.core.model.PostView;

import java.util.List;

/**
 * One numbered feed page: the pinned guideline band (page one only), the 20
 * NEWS rows of the requested page, and the backend totals of the whole live
 * set.
 */
public record PostPage(List<PostView> guidelines, List<PostView> posts, int page, int size,
                long totalElements, int totalPages) {
}
