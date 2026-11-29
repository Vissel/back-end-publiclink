package com.qrpublic.apartment.news.domain;

import com.qrpublic.apartment.news.entity.NewsImageEntity;

/**
 * An image row plus its bytes, handed from the service to the controller for
 * the download response (comment-app's CommentDownload arrangement).
 */
public record NewsDownload(NewsImageEntity image, byte[] bytes) {
}
