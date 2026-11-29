package com.qrpublic.apartment.news.request;

import lombok.Data;

/**
 * Plain-field part of a multipart post creation. The files ride as separate
 * FileParts and the post TYPE comes from the route (admin endpoints create
 * guidelines), so neither appears in this body — and identity never does
 * either, it is the gateway-forwarded X-User-ID.
 */
@Data
public class CreatePostRequest {
    private String title;
    private String body;
}
