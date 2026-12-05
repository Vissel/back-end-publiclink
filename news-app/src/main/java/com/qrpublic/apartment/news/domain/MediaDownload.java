package com.qrpublic.apartment.news.domain;

import com.qrpublic.apartment.news.entity.NewsMediaEntity;

import java.nio.file.Path;

/**
 * One active attachment plus the path its bytes live at, handed from the
 * service to the controller for a (possibly ranged) streaming response.
 *
 * <p>
 * The path, not the bytes: a 50 MB video must never be read into the heap just
 * to be written back out. The controller delegates to Spring's
 * {@code ResourceHttpMessageWriter}, which understands {@code Range} and
 * answers
 * 206/416 correctly.
 */
public record MediaDownload(NewsMediaEntity media, Path path) {
}
