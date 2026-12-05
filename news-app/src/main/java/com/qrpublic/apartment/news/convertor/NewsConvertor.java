package com.qrpublic.apartment.news.convertor;

import com.qrpublic.apartment.news.core.model.ImageView;
import com.qrpublic.apartment.news.core.model.MediaKind;
import com.qrpublic.apartment.news.core.model.MediaView;
import com.qrpublic.apartment.news.core.model.PendingRequestView;
import com.qrpublic.apartment.news.core.model.PostView;
import com.qrpublic.apartment.news.entity.NewsModerationRequestEntity;
import com.qrpublic.apartment.news.entity.NewsPostEventEntity;
import com.qrpublic.apartment.news.response.MediaDTO;
import com.qrpublic.apartment.news.response.ModerationRequestDTO;
import com.qrpublic.apartment.news.response.PendingRequestDTO;
import com.qrpublic.apartment.news.response.PostDTO;
import com.qrpublic.apartment.news.response.PostEventDTO;
import com.qrpublic.apartment.news.response.PostImageDTO;

import java.sql.Timestamp;
import java.util.List;

/**
 * View-to-DTO mapping. The internal row id never reaches the wire; media URLs
 * are relative to this service's gateway namespace (/news) so the frontend only
 * prepends the gateway base.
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

        dto.setVersion(view.getVersion());
        dto.setContentRevision(view.getContentRevision());
        dto.setLastEditedBy(view.getLastEditedBy());
        dto.setDeletedAt(toIso(view.getDeletedAt()));
        dto.setDeletedBy(view.getDeletedBy());
        dto.setDeletedActorKind(view.getDeletedActorKind());
        dto.setDeletionReason(view.getDeletionReason());
        dto.setDeletionReasonCode(view.getDeletionReasonCode());
        dto.setDeletionGeneration(view.getDeletionGeneration());
        dto.setRestoreUntil(toIso(view.getRestoreUntil()));
        dto.setPosterDeleteDeadline(toIso(view.getPosterDeleteDeadline()));

        dto.setCanEdit(view.isCanEdit());
        dto.setCanDelete(view.isCanDelete());
        dto.setCanRequestModeration(view.isCanRequestModeration());
        dto.setCanRestore(view.isCanRestore());

        List<MediaView> media = view.getMedia();
        dto.setMedia(media == null ? List.of() : media.stream().map(NewsConvertor::toDTO).toList());
        List<ImageView> images = view.getImages();
        dto.setImages(images == null ? List.of()
                : images.stream()
                        .map(NewsConvertor::toDTO)
                        .toList());

        PendingRequestView pending = view.getPendingRequest();
        if (pending != null) {
            PendingRequestDTO dtoPending = new PendingRequestDTO();
            dtoPending.setUuid(pending.uuid());
            dtoPending.setAction(pending.action());
            dtoPending.setReason(pending.reason());
            dtoPending.setRequestedBy(pending.requestedBy());
            dtoPending.setDeadlineAt(toIso(pending.deadlineAt()));
            dto.setPendingRequest(dtoPending);
        }
        return dto;
    }

    public static List<PostDTO> toDTOs(List<PostView> views) {
        return views.stream().map(NewsConvertor::toDTO).toList();
    }

    public static MediaDTO toDTO(MediaView view) {
        MediaDTO dto = new MediaDTO();
        dto.setUuid(view.getUuid());
        dto.setKind(view.getKind() == null ? MediaKind.FILE.name() : view.getKind().name());
        dto.setOrdinal(view.getOrdinal());
        dto.setFileName(view.getFileName());
        dto.setMimeType(view.getMimeType());
        dto.setSizeBytes(view.getSizeBytes());
        dto.setWidthPx(view.getWidthPx());
        dto.setHeightPx(view.getHeightPx());
        if (view.getUuid() != null) {
            dto.setUrl("/news/api/v1/public/media/" + view.getUuid());
        }
        return dto;
    }

    public static ModerationRequestDTO toDTO(NewsModerationRequestEntity request, String postUuid,
            String postTitle, String postType, boolean postDeleted, String authorUsername) {
        ModerationRequestDTO dto = new ModerationRequestDTO();
        dto.setUuid(request.getUuid());
        dto.setPostUuid(postUuid);
        dto.setPostTitle(postTitle);
        dto.setPostType(postType);
        dto.setPostDeleted(postDeleted);
        dto.setAuthorUsername(authorUsername);
        dto.setAction(request.getAction());
        dto.setReason(request.getReason());
        dto.setRequestedBy(request.getRequestedBy());
        dto.setCreatedAt(toIso(request.getCreatedAt()));
        dto.setDeadlineAt(toIso(request.getDeadlineAt()));
        dto.setStatus(request.getStatus());
        dto.setCompletedBy(request.getCompletedBy());
        dto.setCompletedActorKind(request.getCompletedActorKind());
        dto.setCompletedAt(toIso(request.getCompletedAt()));
        dto.setCompletionNote(request.getCompletionNote());
        dto.setExecutedAt(toIso(request.getExecutedAt()));
        return dto;
    }

    public static PostEventDTO toDTO(NewsPostEventEntity event) {
        PostEventDTO dto = new PostEventDTO();
        dto.setUuid(event.getUuid());
        dto.setEventType(event.getEventType());
        dto.setActorUsername(event.getActorUsername());
        dto.setActorKind(event.getActorKind());
        dto.setDetail(event.getDetail());
        dto.setOccurredAt(toIso(event.getOccurredAt()));
        return dto;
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
            dto.setUrl("/news/api/v1/public/media/" + view.getUuid());
        }
        return dto;
    }

    private static String toIso(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant().toString();
    }
}
