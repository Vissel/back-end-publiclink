package com.qrpublic.apartment.news.convertor;

import com.qrpublic.apartment.news.core.model.ImageView;
import com.qrpublic.apartment.news.core.model.PostView;
import com.qrpublic.apartment.news.response.PostDTO;
import com.qrpublic.apartment.news.response.PostImageDTO;

import java.sql.Timestamp;
import java.util.List;

/**
 * View-to-DTO mapping. The internal row id never reaches the wire; image
 * URLs are relative to this service's gateway namespace (/news) so the
 * frontend only prepends the gateway base.
 */
public final class NewsConvertor {

    private NewsConvertor() {
    }

    public static PostDTO toDTO(PostView view) {
        if (view == null) {
            return null;
        }
        PostDTO dto = new PostDTO();
        dto.setUuid(view.getUuid());
        dto.setType(view.getType());
        dto.setTitle(view.getTitle());
        dto.setBody(view.getBody());
        dto.setAuthorUsername(view.getAuthorUsername());
        dto.setAuthorDisplayName(view.getAuthorDisplayName());
        dto.setUpCount(view.getUpCount());
        dto.setDownCount(view.getDownCount());
        dto.setScore(view.getScore());
        dto.setShareCount(view.getShareCount());
        dto.setCommentCount(view.getCommentCount());
        dto.setMyVote(view.getMyVote());
        dto.setDeleted(view.isDeleted());
        dto.setCreatedAt(toIso(view.getCreatedAt()));
        dto.setEditedAt(toIso(view.getEditedAt()));
        List<ImageView> images = view.getImages();
        dto.setImages(images == null ? List.of()
                : images.stream()
                        .map(NewsConvertor::toDTO)
                        .toList());
        return dto;
    }

    public static List<PostDTO> toDTOs(List<PostView> views) {
        return views.stream().map(NewsConvertor::toDTO).toList();
    }

    private static PostImageDTO toDTO(ImageView view) {
        PostImageDTO dto = new PostImageDTO();
        dto.setUuid(view.getUuid());
        dto.setOrdinal(view.getOrdinal());
        dto.setFileName(view.getFileName());
        dto.setMimeType(view.getMimeType());
        dto.setSizeBytes(view.getSizeBytes());
        dto.setWidthPx(view.getWidthPx());
        dto.setHeightPx(view.getHeightPx());
        if (view.getUuid() != null) {
            dto.setUrl("/news/api/v1/public/image/" + view.getUuid());
        }
        return dto;
    }

    private static String toIso(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant().toString();
    }
}
