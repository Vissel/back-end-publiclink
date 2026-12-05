package com.qrpublic.apartment.news.domain;

/**
 * One uploaded multipart file, before any policy runs.
 *
 * <p>
 * Same shape as {@code ImageUploadPayload}; generalised when posts started
 * accepting video and documents. The bytes are already capped by the
 * controller's streaming read, and the media domain re-checks kind, container
 * and size before anything reaches the disk.
 */
public record MediaUploadPayload(byte[] bytes, String fileName, String contentType) {
}
