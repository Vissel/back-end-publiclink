package com.qrpublic.apartment.news.request;

import lombok.Data;

/**
 * Author-only title/body edit. Images are immutable once posted (v1), so no
 * files ride this request; a null body clears the text.
 */
@Data
public class EditPostRequest {
    private String title;
    private String body;
}
