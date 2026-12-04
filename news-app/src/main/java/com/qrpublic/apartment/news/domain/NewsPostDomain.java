package com.qrpublic.apartment.news.domain;

import com.qrpublic.apartment.news.core.model.ImageView;
import com.qrpublic.apartment.news.core.model.ImageModel;
import com.qrpublic.apartment.news.core.model.PostType;
import com.qrpublic.apartment.news.core.model.PostView;
import com.qrpublic.apartment.news.core.service.CoreNewsService;
import com.qrpublic.apartment.news.entity.NewsImageEntity;
import com.qrpublic.apartment.news.entity.NewsPostEntity;
import com.qrpublic.apartment.news.entity.NewsVoteEntity;
import com.qrpublic.apartment.news.exception.ApplicationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The news feed itself: posting, listing, detail, editing, deleting, sharing.
 *
 * Feed rules:
 * - The sorted page is NEWS only; GUIDELINE rows return as a separate pinned
 * band, and only on the first page, so the band never repeats mid-scroll.
 * - Two sorts, both keyset-paged so a page never splits on concurrent writes:
 * "new" walks (created_at, id) down, "top" walks (score, id) down. The
 * cursor is "{millis}:{id}" for new and "{score}:{id}" for top; the client
 * only echoes it back.
 *
 * Identity: the author is the gateway-forwarded X-User-ID, never a body
 * field. Edit and delete are author-only. Images are validated and written
 * BEFORE the post row exists, so a refused upload never leaves a half post.
 */
@Slf4j
@Component
public class NewsPostDomain {

    /** Guideline rows shown in the pinned band. */
    private static final int GUIDELINE_BAND_LIMIT = 5;

    @Autowired
    private CoreNewsService coreNewsService;

    @Autowired
    private NewsImageDomain imageDomain;

    @Autowired
    private AuthorProfileDomain authorProfileDomain;

    @Autowired
    private CommentCountClient commentCountClient;

    @Value("${news.max-title-length:300}")
    private int maxTitleLength;

    @Value("${news.max-body-length:10000}")
    private int maxBodyLength;

    @Value("${news.max-images:4}")
    private int maxImages;

    // ------------------------------------------------------------------ listing

    /**
     * One feed page. The caller may be null (anonymous permit-all read);
     * when the gateway forwarded an identity from a validated JWT the page
     * carries that viewer's votes too.
     */
    public FeedPage feed(boolean top, String cursor, int limit, String callerUsername) {
        Timestamp cursorTime = null;
        Integer cursorScore = null;
        Long cursorId = null;
        if (cursor != null && !cursor.isBlank()) {
            int colon = cursor.indexOf(':');
            try {
                String first = cursor.substring(0, colon);
                if (top) {
                    cursorScore = Integer.parseInt(first);
                } else {
                    cursorTime = new Timestamp(Long.parseLong(first));
                }
                cursorId = Long.parseLong(cursor.substring(colon + 1));
            } catch (RuntimeException e) {
                throw new ApplicationException("Invalid cursor.", 400);
            }
        }

        List<NewsPostEntity> rows = coreNewsService.findFeedPage(top, cursorTime, cursorScore, cursorId, limit);
        List<NewsPostEntity> guidelines = cursor == null || cursor.isBlank()
                ? coreNewsService.findGuidelines(GUIDELINE_BAND_LIMIT)
                : List.of();

        List<PostView> posts = enrich(toViews(rows), callerUsername);
        List<PostView> pinned = enrich(toViews(guidelines), null);

        String nextCursor = null;
        if (rows.size() == limit) {
            NewsPostEntity last = rows.get(rows.size() - 1);
            long head = top ? last.getScore() : last.getCreatedAt().getTime();
            nextCursor = head + ":" + last.getId();
        }
        return new FeedPage(pinned, posts, nextCursor);
    }

    public PostView detail(String uuid, String callerUsername) {
        NewsPostEntity post = requirePost(uuid);
        List<PostView> views = enrich(List.of(toView(post)), callerUsername);
        return views.get(0);
    }

    // ------------------------------------------------------------------ writing

    /**
     * Posts a NEWS or GUIDELINE row with 0..N images. The type is decided by
     * the route the caller came in on (admin endpoints create GUIDELINEs),
     * never by a body field.
     */
    public PostView create(PostType type, String rawTitle, String rawBody,
            List<ImageUploadPayload> uploads, String authorUsername) {
        if (authorUsername == null || authorUsername.isBlank()) {
            throw new ApplicationException("Authentication is required.", 401);
        }
        String title = rawTitle == null ? "" : rawTitle.trim();
        if (title.isEmpty()) {
            throw new IllegalArgumentException("A title is required.");
        }
        if (title.length() > maxTitleLength) {
            throw new IllegalArgumentException("Title is longer than " + maxTitleLength + " characters.");
        }
        String body = rawBody == null ? "" : rawBody.trim();
        if (body.length() > maxBodyLength) {
            throw new IllegalArgumentException("Body is longer than " + maxBodyLength + " characters.");
        }
        boolean hasUploads = uploads != null && !uploads.isEmpty();
        if (hasUploads && uploads.size() > maxImages) {
            throw new IllegalArgumentException("At most " + maxImages + " images per post.");
        }

        List<ImageModel> stored = hasUploads
                ? uploads.stream()
                        .map(upload -> imageDomain.store(upload.bytes(), upload.fileName(), upload.contentType()))
                        .toList()
                : List.of();

        Timestamp now = new Timestamp(System.currentTimeMillis());
        NewsPostEntity entity = new NewsPostEntity();
        entity.setUuid(UUID.randomUUID().toString());
        entity.setPostType(type.name());
        entity.setTitle(title);
        entity.setBody(body.isEmpty() ? null : body);
        entity.setAuthorUsername(authorUsername);
        entity.setAuthorDisplayName(truncate(authorProfileDomain.resolveDisplayName(authorUsername), 255));
        entity.setDeleted(false);
        entity.setCreatedAt(now);
        NewsPostEntity saved = coreNewsService.savePost(entity);

        for (int ordinal = 0; ordinal < stored.size(); ordinal++) {
            ImageModel model = stored.get(ordinal);
            NewsImageEntity image = new NewsImageEntity();
            image.setUuid(UUID.randomUUID().toString());
            image.setPostId(saved.getId());
            image.setOrdinal(ordinal);
            image.setFileName(model.getFileName());
            image.setMimeType(model.getMimeType());
            image.setSizeBytes(model.getSizeBytes());
            image.setWidthPx(model.getWidthPx());
            image.setHeightPx(model.getHeightPx());
            image.setStorageKey(model.getStorageKey());
            image.setCreatedAt(now);
            coreNewsService.saveImage(image);
        }
        log.info("News post {} ({}) created by {} with {} images",
                saved.getUuid(), type, authorUsername, stored.size());

        PostView view = toView(saved);
        view.setImages(imageViews(List.of(saved.getId())).getOrDefault(saved.getId(), List.of()));
        return view;
    }

    /** Author-only title/body edit; images stay immutable once posted. */
    public PostView edit(String uuid, String rawTitle, String rawBody, String callerUsername) {
        NewsPostEntity post = requirePost(uuid);
        requireAuthor(post, callerUsername);
        String title = rawTitle == null ? "" : rawTitle.trim();
        if (title.isEmpty()) {
            throw new IllegalArgumentException("A title is required.");
        }
        if (title.length() > maxTitleLength) {
            throw new IllegalArgumentException("Title is longer than " + maxTitleLength + " characters.");
        }
        String body = rawBody == null ? "" : rawBody.trim();
        if (body.length() > maxBodyLength) {
            throw new IllegalArgumentException("Body is longer than " + maxBodyLength + " characters.");
        }
        post.setTitle(title);
        post.setBody(body.isEmpty() ? null : body);
        post.setEditedAt(new Timestamp(System.currentTimeMillis()));
        return detailOf(coreNewsService.savePost(post), callerUsername);
    }

    /**
     * Author-only soft delete; the row stays so its thread and link explain
     * themselves.
     */
    public void delete(String uuid, String callerUsername) {
        NewsPostEntity post = requirePost(uuid);
        requireAuthor(post, callerUsername);
        if (post.isDeleted()) {
            return;
        }
        post.setDeleted(true);
        post.setBody(null);
        coreNewsService.savePost(post);
        log.info("News post {} deleted by {}", post.getUuid(), post.getAuthorUsername());
    }

    /**
     * One share click counted after the client copied the link. Public by
     * design (the copy works for anonymous readers too); v1 accepts that the
     * counter counts clicks, not unique humans.
     */
    public int share(String uuid) {
        NewsPostEntity post = requirePost(uuid);
        if (post.isDeleted()) {
            throw new ApplicationException("This post was deleted.", 404);
        }
        return coreNewsService.incrementShare(post.getId()).getShareCount();
    }

    // ---------------------------------------------------------------- enrichment

    /** One entity to a fully enriched view (detail/edit responses). */
    private PostView detailOf(NewsPostEntity post, String callerUsername) {
        return enrich(List.of(toView(post)), callerUsername).get(0);
    }

    /**
     * Adds images, the viewer's votes and live comment counts to a batch of
     * views. Comment counts come from comment-app best effort (0 when the
     * service is unreachable); votes only when a caller is known.
     */
    private List<PostView> enrich(List<PostView> views, String callerUsername) {
        if (views.isEmpty()) {
            return views;
        }
        List<Long> ids = views.stream().map(PostView::getId).toList();
        Map<Long, List<ImageView>> images = imageViews(ids);

        Map<Long, Integer> myVotes = new HashMap<>();
        if (callerUsername != null && !callerUsername.isBlank()) {
            for (NewsVoteEntity vote : coreNewsService.findMyVotes(callerUsername, ids)) {
                myVotes.put(vote.getPostId(), vote.getVote());
            }
        }

        List<CommentCountClient.CountKey> keys = views.stream()
                .map(view -> new CommentCountClient.CountKey(commentTargetType(view.getType()), view.getUuid()))
                .toList();
        Map<String, Long> counts = commentCountClient.counts(keys);
        Map<String, String> authorNames = authorProfileDomain.resolveDisplayNames(
                views.stream().map(PostView::getAuthorUsername).toList());

        for (PostView view : views) {
            String name = authorNames.get(view.getAuthorUsername());
            if (name != null && !name.isBlank() && !name.equals(view.getAuthorUsername())) {
                view.setAuthorDisplayName(name);
            } else if (view.getAuthorDisplayName() == null || view.getAuthorDisplayName().isBlank()) {
                view.setAuthorDisplayName(view.getAuthorUsername());
            }
            view.setImages(images.getOrDefault(view.getId(), List.of()));
            view.setMyVote(myVotes.get(view.getId()));
            view.setCommentCount(counts.getOrDefault(
                    commentTargetType(view.getType()) + ":" + view.getUuid(), 0L));
        }
        return views;
    }

    /**
     * comment-app's generic target for a post's thread: NEWS posts and guidelines.
     */
    private static String commentTargetType(String postType) {
        return PostType.GUIDELINE.name().equals(postType) ? "GUIDELINE" : "POST";
    }

    private Map<Long, List<ImageView>> imageViews(List<Long> postIds) {
        Map<Long, List<ImageView>> byPost = new HashMap<>();
        for (NewsImageEntity image : coreNewsService.findImages(postIds)) {
            byPost.computeIfAbsent(image.getPostId(), id -> new ArrayList<>()).add(toImageView(image));
        }
        return byPost;
    }

    private static ImageView toImageView(NewsImageEntity image) {
        ImageView view = new ImageView();
        view.setUuid(image.getUuid());
        view.setOrdinal(image.getOrdinal());
        view.setFileName(image.getFileName());
        view.setMimeType(image.getMimeType());
        view.setSizeBytes(image.getSizeBytes());
        view.setWidthPx(image.getWidthPx());
        view.setHeightPx(image.getHeightPx());
        return view;
    }

    // ------------------------------------------------------------------ mapping

    private NewsPostEntity requirePost(String uuid) {
        return coreNewsService.findPostByUuid(uuid)
                .orElseThrow(() -> new ApplicationException("Post not found.", 404));
    }

    private static void requireAuthor(NewsPostEntity post, String callerUsername) {
        if (callerUsername == null || callerUsername.isBlank()) {
            throw new ApplicationException("Authentication is required.", 401);
        }
        if (!post.getAuthorUsername().equals(callerUsername)) {
            throw new ApplicationException("Only the author can change their post.", 403);
        }
    }

    private static List<PostView> toViews(List<NewsPostEntity> rows) {
        List<PostView> views = new ArrayList<>(rows.size());
        for (NewsPostEntity row : rows) {
            views.add(toView(row));
        }
        return views;
    }

    private static PostView toView(NewsPostEntity entity) {
        PostView view = new PostView();
        view.setId(entity.getId());
        view.setUuid(entity.getUuid());
        view.setType(entity.getPostType());
        view.setTitle(entity.getTitle());
        view.setBody(entity.getBody());
        view.setAuthorUsername(entity.getAuthorUsername());
        view.setAuthorDisplayName(entity.getAuthorDisplayName());
        view.setUpCount(entity.getUpCount());
        view.setDownCount(entity.getDownCount());
        view.setScore(entity.getScore());
        view.setShareCount(entity.getShareCount());
        view.setDeleted(entity.isDeleted());
        view.setCreatedAt(entity.getCreatedAt());
        view.setEditedAt(entity.getEditedAt());
        view.setImages(List.of());
        return view;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
