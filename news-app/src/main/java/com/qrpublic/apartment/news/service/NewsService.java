package com.qrpublic.apartment.news.service;

import com.qrpublic.apartment.news.convertor.NewsConvertor;
import com.qrpublic.apartment.news.core.model.ActorKind;
import com.qrpublic.apartment.news.core.model.PostType;
import com.qrpublic.apartment.news.core.model.PostView;
import com.qrpublic.apartment.news.core.service.CoreNewsService;
import com.qrpublic.apartment.news.domain.FeedPage;
import com.qrpublic.apartment.news.domain.MediaDownload;
import com.qrpublic.apartment.news.domain.MediaUploadPayload;
import com.qrpublic.apartment.news.domain.NewsDeliveryClient;
import com.qrpublic.apartment.news.domain.NewsImageDomain;
import com.qrpublic.apartment.news.domain.NewsModerationDomain;
import com.qrpublic.apartment.news.domain.NewsPostDomain;
import com.qrpublic.apartment.news.domain.NewsVoteDomain;
import com.qrpublic.apartment.news.domain.PostPage;
import com.qrpublic.apartment.news.entity.NewsMediaEntity;
import com.qrpublic.apartment.news.entity.NewsPostEntity;
import com.qrpublic.apartment.news.exception.ApplicationException;
import com.qrpublic.apartment.news.request.CreatePostRequest;
import com.qrpublic.apartment.news.request.DeletePostRequest;
import com.qrpublic.apartment.news.request.EditPostRequest;
import com.qrpublic.apartment.news.request.ModerationRequestCreate;
import com.qrpublic.apartment.news.request.RestorePostRequest;
import com.qrpublic.apartment.news.response.FeedResponse;
import com.qrpublic.apartment.news.response.ModerationRequestDTO;
import com.qrpublic.apartment.news.response.NewsHealthResponse;
import com.qrpublic.apartment.news.response.PageOf;
import com.qrpublic.apartment.news.response.PostDTO;
import com.qrpublic.apartment.news.response.PostEventDTO;
import com.qrpublic.apartment.news.response.PostPageResponse;
import com.qrpublic.apartment.news.response.ShareCountDTO;
import com.qrpublic.apartment.news.response.VoteResultDTO;
import com.qrpublic.apartment.news.template.model.Result;
import com.qrpublic.apartment.news.template.service.NewsServiceTemplate;
import com.qrpublic.apartment.news.template.service.ProcessCallback;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.Assert;

import java.util.List;

/**
 * The news module's service layer on the shared template: every method
 * validates in preProcess, delegates the work to the domain in process, and
 * returns the {@link Result} error contract the controllers map onto HTTP.
 *
 * <p>
 * Reads are public (the optional viewer identity only decorates them with
 * myVote and capabilities); writes take the author ONLY from the X-User-ID
 * header. The ROLE decisions happen in the controllers, before this layer runs,
 * because the plan requires a role refusal to precede any business logic
 * (including reading an upload). This layer therefore receives an already
 * chosen {@link ActorKind} rather than guessing one.
 *
 * <p>
 * The {@code caller} / {@code callerUsername} parameters below are a resolved
 * voter key for the public reads: {@code NewsVoterIdentity} has already turned
 * (X-User-ID, X-Device-Id) into either a username or a {@code dev:<uuid>}
 * token, so reads decorate and votes dedupe identically for signed-in and
 * anonymous visitors.
 */
@Slf4j
@Service
public class NewsService {

    /** Fixed feed page size; the backend rejects any other explicit value. */
    public static final int PAGE_SIZE = 20;

    @Autowired
    private NewsServiceTemplate newsServiceTemplate;

    @Autowired
    private NewsPostDomain postDomain;

    @Autowired
    private NewsVoteDomain voteDomain;

    @Autowired
    private NewsImageDomain imageDomain;

    @Autowired
    private NewsModerationDomain moderationDomain;

    @Autowired
    private NewsDeliveryClient deliveryClient;

    @Autowired
    private CoreNewsService coreNewsService;

    @Value("${news.max-title-length:300}")
    private int maxTitleLength;

    @Value("${news.max-body-length:10000}")
    private int maxBodyLength;

    @Value("${news.max-image-bytes:8388608}")
    private long maxImageBytes;

    @Value("${news.max-video-bytes:52428800}")
    private long maxVideoBytes;

    @Value("${news.max-file-bytes:10485760}")
    private long maxFileBytes;

    // -------------------------------------------------------------------- reads

    /** Public liveness probe (routes + service up); carries no business data. */
    public Result<NewsHealthResponse> health() {
        return Result.success(new NewsHealthResponse("UP", "news-app", "/news"));
    }

    /**
     * Legacy cursor feed. Kept so a browser showing the previous bundle keeps
     * working during the release; the SPA uses {@link #feedPage}.
     */
    public Result<FeedResponse> feed(String sortRaw, String cursor, Integer limitRaw, String caller,
            boolean isAdmin, boolean canAuthor) {
        return newsServiceTemplate.execute(new ProcessCallback<String, FeedResponse>() {
            @Override
            public String getRequest() {
                return sortRaw;
            }

            @Override
            public void preProcess(String sort) {
                Assert.isTrue(sort == null || sort.isBlank()
                        || "new".equalsIgnoreCase(sort) || "top".equalsIgnoreCase(sort),
                        "sort must be 'new' or 'top'.");
            }

            @Override
            public FeedResponse process() {
                boolean top = "top".equalsIgnoreCase(sortRaw);
                FeedPage page = postDomain.feed(top, cursor, clamp(limitRaw, 20, 1, PAGE_SIZE), caller);
                FeedResponse response = new FeedResponse();
                response.setGuidelines(NewsConvertor.toDTOs(page.guidelines()));
                response.setPosts(NewsConvertor.toDTOs(page.posts()));
                response.setNextCursor(page.nextCursor());
                response.setPage(1);
                response.setSize(PAGE_SIZE);
                long total = coreNewsService.countLiveNews();
                response.setTotalElements(total);
                long pages = (total + PAGE_SIZE - 1) / PAGE_SIZE;
                response.setTotalPages(pages > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) pages);
                return response;
            }
        });
    }

    /**
     * One numbered feed page (1-based). Only a size of {@value #PAGE_SIZE} is
     * accepted: the product rule is 20 posts per page, and letting a caller ask
     * for 500 would quietly undo the rendering work the page size exists for.
     */
    public Result<PostPageResponse> feedPage(String sortRaw, Integer pageRaw, Integer sizeRaw,
            String caller, boolean isAdmin, boolean canAuthor) {
        return newsServiceTemplate.execute(new ProcessCallback<String, PostPageResponse>() {
            @Override
            public String getRequest() {
                return sortRaw;
            }

            @Override
            public void preProcess(String sort) {
                Assert.isTrue(sort == null || sort.isBlank()
                        || "new".equalsIgnoreCase(sort) || "top".equalsIgnoreCase(sort),
                        "sort must be 'new' or 'top'.");
                Assert.isTrue(pageRaw == null || pageRaw >= 1, "page must be 1 or greater.");
                Assert.isTrue(sizeRaw == null || sizeRaw == PAGE_SIZE,
                        "size must be " + PAGE_SIZE + ".");
            }

            @Override
            public PostPageResponse process() {
                boolean top = "top".equalsIgnoreCase(sortRaw);
                int page = pageRaw == null ? 1 : pageRaw;
                PostPage result = postDomain.feedPage(top, page, PAGE_SIZE, caller, isAdmin, canAuthor);
                PostPageResponse response = new PostPageResponse();
                response.setGuidelines(NewsConvertor.toDTOs(result.guidelines()));
                response.setPosts(NewsConvertor.toDTOs(result.posts()));
                response.setPage(result.page());
                response.setSize(result.size());
                response.setTotalElements(result.totalElements());
                response.setTotalPages(result.totalPages());
                return response;
            }
        });
    }

    public Result<PostDTO> detail(String uuid, String caller, boolean isAdmin, boolean canAuthor) {
        return newsServiceTemplate.execute(new ProcessCallback<String, PostDTO>() {
            @Override
            public String getRequest() {
                return uuid;
            }

            @Override
            public void preProcess(String postUuid) {
                Assert.hasText(postUuid, "Post uuid is required.");
            }

            @Override
            public PostDTO process() {
                return NewsConvertor.toDTO(postDomain.detail(uuid, caller, isAdmin, canAuthor));
            }
        });
    }

    /**
     * One active attachment's bytes path. Public, because news reading is
     * public; the unguessable uuid is the capability. Detached media and media
     * of a deleted post are refused, so a removed or hidden asset cannot be
     * fetched by keeping its old URL.
     */
    public MediaDownload downloadMedia(String uuid) {
        NewsMediaEntity media = coreNewsService.findMediaByUuid(uuid)
                .orElseThrow(() -> new ApplicationException("Media not found.", "MEDIA_NOT_FOUND", 404));
        if (!media.isActive()) {
            throw new ApplicationException("This attachment was removed.", "MEDIA_REMOVED", 404);
        }
        NewsPostEntity post = coreNewsService.findById(media.getPostId())
                .orElseThrow(() -> new ApplicationException("Media not found.", "MEDIA_NOT_FOUND", 404));
        if (post.isDeleted()) {
            throw new ApplicationException("This post was deleted.", "POST_DELETED", 404);
        }
        return new MediaDownload(media, imageDomain.open(media.getStorageKey()));
    }

    /** One counted share click (public: the copy works for anonymous readers). */
    public Result<ShareCountDTO> share(String uuid) {
        return newsServiceTemplate.execute(new ProcessCallback<String, ShareCountDTO>() {
            @Override
            public String getRequest() {
                return uuid;
            }

            @Override
            public void preProcess(String postUuid) {
                Assert.hasText(postUuid, "Post uuid is required.");
            }

            @Override
            public ShareCountDTO process() {
                return new ShareCountDTO(postDomain.share(uuid));
            }
        });
    }

    // ------------------------------------------------------------------- writes

    /** Creates a post of the given type; the type comes from the route. */
    public Result<PostDTO> create(PostType type, CreatePostRequest request,
            List<MediaUploadPayload> uploads, String callerUsername) {
        return newsServiceTemplate.execute(new ProcessCallback<CreatePostRequest, PostDTO>() {
            @Override
            public CreatePostRequest getRequest() {
                return request;
            }

            @Override
            public void preProcess(CreatePostRequest body) {
                Assert.notNull(body, "A post body is required.");
                Assert.notNull(type, "Unknown post type.");
                Assert.hasText(body.getTitle(), "A title is required.");
                Assert.isTrue(body.getTitle().trim().length() <= maxTitleLength,
                        "Title is longer than " + maxTitleLength + " characters.");
                Assert.isTrue(body.getBody() == null || body.getBody().length() <= maxBodyLength,
                        "Body is longer than " + maxBodyLength + " characters.");
                validateUploadSizes(uploads);
            }

            @Override
            public PostDTO process() {
                PostView view = postDomain.createPost(type, request, uploads, callerUsername);
                return NewsConvertor.toDTO(view);
            }
        });
    }

    /**
     * Title/body/media edit. {@code actorKind} was decided by the controller
     * from the caller's roles; the domain re-checks ownership for AUTHOR.
     */
    public Result<PostDTO> edit(String uuid, EditPostRequest request, List<MediaUploadPayload> uploads,
            String callerUsername, ActorKind actorKind) {
        return newsServiceTemplate.execute(new ProcessCallback<String, PostDTO>() {
            @Override
            public String getRequest() {
                return uuid;
            }

            @Override
            public void preProcess(String postUuid) {
                Assert.hasText(postUuid, "Post uuid is required.");
                Assert.notNull(request, "A body with the new title is required.");
                Assert.notNull(request.getExpectedVersion(),
                        "The post version is required; reload the post first.");
                validateUploadSizes(uploads);
            }

            @Override
            public PostDTO process() {
                return NewsConvertor.toDTO(postDomain.editPost(uuid, request.getTitle(),
                        request.getBody(), callerUsername, actorKind, request.getExpectedVersion(),
                        request.getRetainedMediaUuids(), uploads));
            }
        });
    }

    /** Soft delete with a reason; the poster's window is enforced by the domain. */
    public Result<PostDTO> delete(String uuid, DeletePostRequest request, String callerUsername,
            ActorKind actorKind) {
        return newsServiceTemplate.execute(new ProcessCallback<String, PostDTO>() {
            @Override
            public String getRequest() {
                return uuid;
            }

            @Override
            public void preProcess(String postUuid) {
                Assert.hasText(postUuid, "Post uuid is required.");
                Assert.notNull(request, "A delete reason is required.");
                Assert.isTrue(request.getReason() == null || request.getReason().trim().length() <= 2000,
                        "The reason is longer than 2000 characters.");
                Assert.notNull(request.getExpectedVersion(),
                        "The post version is required; reload the post first.");
            }

            @Override
            public PostDTO process() {
                return NewsConvertor.toDTO(postDomain.deletePost(uuid, callerUsername, actorKind,
                        request.getReason(), request.getReasonCode(), request.getExpectedVersion()));
            }
        });
    }

    /** Admin restore inside the 24 hour window. */
    public Result<PostDTO> restore(String uuid, RestorePostRequest request, String admin) {
        return newsServiceTemplate.execute(new ProcessCallback<String, PostDTO>() {
            @Override
            public String getRequest() {
                return uuid;
            }

            @Override
            public void preProcess(String postUuid) {
                Assert.hasText(postUuid, "Post uuid is required.");
                Assert.notNull(request, "A body with the deletion generation is required.");
                Assert.notNull(request.getDeletionGeneration(), "The deletion generation is required.");
            }

            @Override
            public PostDTO process() {
                return NewsConvertor.toDTO(postDomain.restore(uuid, admin,
                        request.getDeletionGeneration(), request.getExpectedVersion()));
            }
        });
    }

    // --------------------------------------------------------------- moderation

    public Result<ModerationRequestDTO> requestModeration(String postUuid, ModerationRequestCreate body,
            String admin) {
        return newsServiceTemplate.execute(new ProcessCallback<ModerationRequestCreate, ModerationRequestDTO>() {
            @Override
            public ModerationRequestCreate getRequest() {
                return body;
            }

            @Override
            public void preProcess(ModerationRequestCreate request) {
                Assert.hasText(postUuid, "Post uuid is required.");
                Assert.notNull(request, "A request body is required.");
                Assert.hasText(request.getAction(), "action is required.");
                Assert.hasText(request.getReason(), "A reason is required.");
                Assert.hasText(request.getDeadlineAt(), "A deadline is required.");
            }

            @Override
            public ModerationRequestDTO process() {
                return moderationDomain.request(postUuid, body.getAction(), body.getReason(),
                        body.getDeadlineAt(), body.getExpectedVersion(), body.getIdempotencyKey(), admin);
            }
        });
    }

    /** The poster's open asks, part of the news-page popup. */
    public Result<PageOf<ModerationRequestDTO>> pendingForAuthor(String author, Integer pageRaw,
            Integer sizeRaw) {
        return newsServiceTemplate.execute(new ProcessCallback<String, PageOf<ModerationRequestDTO>>() {
            @Override
            public String getRequest() {
                return author;
            }

            @Override
            public void preProcess(String name) {
                Assert.hasText(name, "Authentication is required.");
                Assert.isTrue(pageRaw == null || pageRaw >= 1, "page must be 1 or greater.");
                Assert.isTrue(sizeRaw == null || sizeRaw == PAGE_SIZE, "size must be " + PAGE_SIZE + ".");
            }

            @Override
            public PageOf<ModerationRequestDTO> process() {
                int page = pageRaw == null ? 1 : pageRaw;
                return PageOf.of(moderationDomain.pendingForAuthor(author, page, PAGE_SIZE), page,
                        PAGE_SIZE, moderationDomain.countPendingForAuthor(author));
            }
        });
    }

    // ------------------------------------------------------------------- admin

    public Result<PageOf<ModerationRequestDTO>> adminRequests(String status, String action,
            Integer pageRaw, Integer sizeRaw) {
        return newsServiceTemplate.execute(new ProcessCallback<String, PageOf<ModerationRequestDTO>>() {
            @Override
            public String getRequest() {
                return status;
            }

            @Override
            public void preProcess(String statusFilter) {
                Assert.isTrue(NewsModerationDomain.isKnownStatus(statusFilter), "Unknown status filter.");
                Assert.isTrue(pageRaw == null || pageRaw >= 1, "page must be 1 or greater.");
                Assert.isTrue(sizeRaw == null || sizeRaw == PAGE_SIZE, "size must be " + PAGE_SIZE + ".");
            }

            @Override
            public PageOf<ModerationRequestDTO> process() {
                int page = pageRaw == null ? 1 : pageRaw;
                PageOf<ModerationRequestDTO> result = PageOf.of(
                        moderationDomain.adminLog(status, action, page, PAGE_SIZE), page, PAGE_SIZE,
                        moderationDomain.countAdminLog(status, action));
                attachDeliveryStatus(result.getItems());
                return result;
            }
        });
    }

    /**
     * Adds delivery receipts to a page of requests. A receiver that cannot be
     * reached leaves the row UNKNOWN — never "delivered" — because a status we
     * could not read is not a success.
     */
    private void attachDeliveryStatus(List<ModerationRequestDTO> items) {
        if (items.isEmpty()) {
            return;
        }
        var receipts = deliveryClient.statuses(items.stream().map(ModerationRequestDTO::getUuid).toList());
        for (ModerationRequestDTO item : items) {
            var receipt = receipts.get(item.getUuid());
            item.setDeliveryStatus(receipt == null ? "UNKNOWN" : receipt.status());
            item.setDeliveryAttempts(receipt == null ? null : receipt.attempts());
        }
    }

    /**
     * Management listing of posts. Includes posts deleted WITHOUT a prior
     * request, which is the only way an admin can find them to restore: the
     * request log alone would hide a poster's own deletion.
     */
    public Result<PostPageResponse> adminPosts(String type, String author, String deleted,
            Integer pageRaw, Integer sizeRaw) {
        return newsServiceTemplate.execute(new ProcessCallback<String, PostPageResponse>() {
            @Override
            public String getRequest() {
                return deleted;
            }

            @Override
            public void preProcess(String deletedFilter) {
                Assert.isTrue(deletedFilter == null || deletedFilter.isBlank()
                        || "ALL".equalsIgnoreCase(deletedFilter)
                        || "LIVE".equalsIgnoreCase(deletedFilter)
                        || "DELETED".equalsIgnoreCase(deletedFilter),
                        "deleted must be ALL, LIVE or DELETED.");
                Assert.isTrue(pageRaw == null || pageRaw >= 1, "page must be 1 or greater.");
                Assert.isTrue(sizeRaw == null || sizeRaw == PAGE_SIZE, "size must be " + PAGE_SIZE + ".");
            }

            @Override
            public PostPageResponse process() {
                int page = pageRaw == null ? 1 : pageRaw;
                List<NewsPostEntity> rows = coreNewsService.findAdminPage(type, author, deleted, page,
                        PAGE_SIZE);
                long total = coreNewsService.countAdminPage(type, author, deleted);
                PostPageResponse response = new PostPageResponse();
                response.setGuidelines(List.of());
                response.setPosts(NewsConvertor.toDTOs(postDomain.adminViews(rows)));
                response.setPage(page);
                response.setSize(PAGE_SIZE);
                response.setTotalElements(total);
                long pages = (total + PAGE_SIZE - 1) / PAGE_SIZE;
                response.setTotalPages(pages > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) pages);
                return response;
            }
        });
    }

    /** The append-only audit trail of one post. */
    public Result<PageOf<PostEventDTO>> events(String postUuid, Integer pageRaw, Integer sizeRaw) {
        return newsServiceTemplate.execute(new ProcessCallback<String, PageOf<PostEventDTO>>() {
            @Override
            public String getRequest() {
                return postUuid;
            }

            @Override
            public void preProcess(String uuid) {
                Assert.hasText(uuid, "Post uuid is required.");
                Assert.isTrue(pageRaw == null || pageRaw >= 1, "page must be 1 or greater.");
                Assert.isTrue(sizeRaw == null || sizeRaw == PAGE_SIZE, "size must be " + PAGE_SIZE + ".");
            }

            @Override
            public PageOf<PostEventDTO> process() {
                NewsPostEntity post = coreNewsService.findPostByUuid(postUuid)
                        .orElseThrow(() -> new ApplicationException("Post not found.", "POST_NOT_FOUND", 404));
                int page = pageRaw == null ? 1 : pageRaw;
                return PageOf.of(coreNewsService.findEvents(post.getId(), page, PAGE_SIZE).stream()
                        .map(NewsConvertor::toDTO).toList(), page, PAGE_SIZE,
                        coreNewsService.countEvents(post.getId()));
            }
        });
    }

    /** Moderation asks against one post (management detail). */
    public Result<List<ModerationRequestDTO>> requestsOfPost(String postUuid) {
        return newsServiceTemplate.execute(new ProcessCallback<String, List<ModerationRequestDTO>>() {
            @Override
            public String getRequest() {
                return postUuid;
            }

            @Override
            public void preProcess(String uuid) {
                Assert.hasText(uuid, "Post uuid is required.");
            }

            @Override
            public List<ModerationRequestDTO> process() {
                return moderationDomain.forPost(postUuid);
            }
        });
    }

    public Result<VoteResultDTO> vote(String uuid, Integer requested, String callerUsername) {
        return newsServiceTemplate.execute(new ProcessCallback<String, VoteResultDTO>() {
            @Override
            public String getRequest() {
                return uuid;
            }

            @Override
            public void preProcess(String postUuid) {
                Assert.hasText(postUuid, "Post uuid is required.");
            }

            @Override
            public VoteResultDTO process() {
                NewsVoteDomain.VoteOutcome outcome = voteDomain.vote(uuid, requested, callerUsername);
                VoteResultDTO dto = new VoteResultDTO();
                dto.setUpCount(outcome.upCount());
                dto.setDownCount(outcome.downCount());
                dto.setScore(outcome.score());
                dto.setMyVote(outcome.myVote());
                return dto;
            }
        });
    }

    // ------------------------------------------------------------------ helpers

    /**
     * Per-kind hard ceilings while reading one multipart upload into memory.
     * The controller caps the stream at the largest of them; this refinement
     * refuses an image that is small enough for a video but too big for an
     * image before the media domain has to reason about it.
     */
    private void validateUploadSizes(List<MediaUploadPayload> uploads) {
        if (uploads == null) {
            return;
        }
        for (MediaUploadPayload upload : uploads) {
            if (upload == null || upload.bytes() == null) {
                continue;
            }
            Assert.isTrue(upload.bytes().length <= maxVideoBytes,
                    "An uploaded file is larger than the allowed limit.");
            Assert.isTrue(upload.bytes().length <= Math.max(maxImageBytes,
                    Math.max(maxVideoBytes, maxFileBytes)),
                    "An uploaded file is larger than the allowed limit.");
        }
    }

    private static int clamp(Integer value, int fallback, int min, int max) {
        if (value == null) {
            return fallback;
        }
        return Math.max(min, Math.min(max, value));
    }
}
