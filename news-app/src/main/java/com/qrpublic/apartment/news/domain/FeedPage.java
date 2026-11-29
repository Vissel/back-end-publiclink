package com.qrpublic.apartment.news.domain;

import com.qrpublic.apartment.news.core.model.PostView;

import java.util.List;

/**
 * One feed response: the pinned guideline band (populated on the first page
 * only, so the band never repeats mid-scroll), the sorted NEWS page and the
 * cursor to continue with (null when the end is reached).
 */
public record FeedPage(List<PostView> guidelines, List<PostView> posts, String nextCursor) {
}
