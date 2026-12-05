package com.qrpublic.apartment.core.model;

import lombok.Data;

@Data
public class PictureModel {
    private String data;
    private String mediaType;
    /**
     * uuid of an uploaded media asset whose bytes live on disk. Set instead of
     * {@link #data} on the reference path; when both are present the reference
     * wins, so a re-sent inline copy cannot re-grow the row that was migrated.
     */
    private String attachmentId;
}
