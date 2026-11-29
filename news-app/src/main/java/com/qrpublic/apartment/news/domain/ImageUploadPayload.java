package com.qrpublic.apartment.news.domain;

/**
 * One uploaded file read into memory by the controller, before any validation.
 * Mirrors comment-app's CommentUploadPayload.
 */
public record ImageUploadPayload(byte[] bytes, String fileName, String contentType) {
}
