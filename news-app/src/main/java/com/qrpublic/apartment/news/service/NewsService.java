package com.qrpublic.apartment.news.service;

import com.qrpublic.apartment.news.convertor.NewsConvertor;
import com.qrpublic.apartment.news.core.model.PostType;
import com.qrpublic.apartment.news.core.model.PostView;
import com.qrpublic.apartment.news.core.service.CoreNewsService;
import com.qrpublic.apartment.news.domain.FeedPage;
import com.qrpublic.apartment.news.domain.ImageUploadPayload;
import com.qrpublic.apartment.news.domain.NewsDownload;
import com.qrpublic.apartment.news.domain.NewsImageDomain;
import com.qrpublic.apartment.news.domain.NewsPostDomain;
import com.qrpublic.apartment.news.domain.NewsVoteDomain;
import com.qrpublic.apartment.news.entity.NewsImageEntity;
import com.qrpublic.apartment.news.exception.ApplicationException;
import com.qrpublic.apartment.news.request.CreatePostRequest;
import com.qrpublic.apartment.news.request.EditPostRequest;
import com.qrpublic.apartment.news.response.FeedResponse;
import com.qrpublic.apartment.news.response.NewsHealthResponse;
import com.qrpublic.apartment.news.response.PostDTO;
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
 * Feed and detail reads are public (the optional viewer identity only decorates
 * them with myVote); writes take the author ONLY from the X-User-ID header the
 * controller passes down here.
 *
 * <p>
 * The {@code caller} / {@code callerUsername} parameters below are a resolved
 * voter key, not a raw header: {@code NewsVoterIdentity} has already turned
 * (X-User-ID, X-Device-Id) into either a username or a {@code dev:<uuid>}
 * token,
 * so reads decorate and votes dedupe identically for signed-in and anonymous
 * visitors.
 */
@Slf4j
@Service
public class NewsService {

    @Autowired
    private NewsServiceTemplate newsServiceTemplate;

    @Autowired
    private NewsPostDomain postDomain;

    @Autowired
    private NewsVoteDomain voteDomain;

    @Autowired
    private NewsImageDomain imageDomain;

    @Autowired
    private CoreNewsService coreNewsService;

    @Value("${news.max-title-length:300}")
    private int maxTitleLength;

    @Value("${news.max-body-length:10000}")
    private int maxBodyLength;

    @Value("${news.max-image-bytes:8388608}")
    private long maxImageBytes;

    // -------------------------------------------------------------------- reads

    /** Public liveness probe (routes + service up); carries no business data. */
    public Result<NewsHealthResponse> health() {
        return Result.success(new NewsHealthResponse("UP", "news-app", "/news"));
    }

    /**
     * One feed page. {@code sort} is "new" (default) or "top"; the caller
     * (gateway-forwarded, optional) only adds the viewer's own votes.
     */
    public Result<FeedResponse> feed(String sortRaw, String cursor, Integer limitRaw, String caller) {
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
                FeedPage page = postDomain.feed(top, cursor, clamp(limitRaw, 10, 1, 50), caller);
                FeedResponse response = new FeedResponse();
                response.setGuidelines(NewsConvertor.toDTOs(page.guidelines()));
                response.setPosts(NewsConvertor.toDTOs(page.posts()));
                response.setNextCursor(page.nextCursor());
                return response;
            }
        });
    }

    public Result<PostDTO> detail(String uuid, String caller) {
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
                return NewsConvertor.toDTO(postDomain.detail(uuid, caller));
            }
        });
    }

    /**
     * Bytes of one post image. News reads are public, so the unguessable uuid
     * in the URL is the capability (comment-app's attachment arrangement).
     */
    public NewsDownload downloadImage(String uuid) {
        NewsImageEntity image = coreNewsService.findImageByUuid(uuid)
                .orElseThrow(() -> new ApplicationException("Image not found.", 404));
        return new NewsDownload(image, imageDomain.load(image.getStorageKey()));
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
            List<ImageUploadPayload> uploads, String callerUsername) {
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
                if (uploads != null) {
                    for (ImageUploadPayload upload : uploads) {
                        Assert.isTrue(upload == null || upload.bytes() == null
                                || upload.bytes().length <= maxImageBytes,
                                "An uploaded file is larger than the allowed limit.");
                    }
                }
            }

            @Override
            public PostDTO process() {
                PostView view = postDomain.create(type, request.getTitle(), request.getBody(),
                        uploads, callerUsername);
                return NewsConvertor.toDTO(view);
            }
        });
    }

    public Result<PostDTO> edit(String uuid, EditPostRequest request, String callerUsername) {
        return newsServiceTemplate.execute(new ProcessCallback<String, PostDTO>() {
            @Override
            public String getRequest() {
                return uuid;
            }

            @Override
            public void preProcess(String postUuid) {
                Assert.hasText(postUuid, "Post uuid is required.");
                Assert.notNull(request, "A body with the new title is required.");
            }

            @Override
            public PostDTO process() {
                return NewsConvertor.toDTO(postDomain.edit(uuid, request.getTitle(),
                        request.getBody(), callerUsername));
            }
        });
    }

    public Result<Void> delete(String uuid, String callerUsername) {
        return newsServiceTemplate.execute(new ProcessCallback<String, Void>() {
            @Override
            public String getRequest() {
                return uuid;
            }

            @Override
            public void preProcess(String postUuid) {
                Assert.hasText(postUuid, "Post uuid is required.");
            }

            @Override
            public Void process() {
                postDomain.delete(uuid, callerUsername);
                return null;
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

    private static int clamp(Integer value, int fallback, int min, int max) {
        if (value == null) {
            return fallback;
        }
        return Math.max(min, Math.min(max, value));
    }
}
