package com.qrpublic.apartment.news.domain;

import com.qrpublic.apartment.news.core.model.ActorKind;
import com.qrpublic.apartment.news.core.model.ImageView;
import com.qrpublic.apartment.news.core.model.MediaKind;
import com.qrpublic.apartment.news.core.model.MediaModel;
import com.qrpublic.apartment.news.core.model.MediaView;
import com.qrpublic.apartment.news.core.model.PendingRequestView;
import com.qrpublic.apartment.news.core.model.PostType;
import com.qrpublic.apartment.news.core.model.PostView;
import com.qrpublic.apartment.news.core.service.CoreNewsService;
import com.qrpublic.apartment.news.core.service.NewsClock;
import com.qrpublic.apartment.news.entity.NewsMediaEntity;
import com.qrpublic.apartment.news.entity.NewsModerationRequestEntity;
import com.qrpublic.apartment.news.entity.NewsPostEntity;
import com.qrpublic.apartment.news.entity.NewsVoteEntity;
import com.qrpublic.apartment.news.exception.ApplicationException;
import com.qrpublic.apartment.news.request.CreatePostRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * The news feed itself: posting, listing, detail, editing, deleting, sharing,
 * restoring.
 *
 * <p>
 * Feed rules:
 * <ul>
 * <li>The sorted page is NEWS only; GUIDELINE rows return as a separate pinned
 * band, and only on the first page, so the band never repeats.</li>
 * <li>Numbered paging (1-based, 20 rows) is the shape the SPA uses; the old
 * keyset cursor is still served for readers that have not been reloaded.</li>
 * </ul>
 *
 * <p>
 * Lifecycle rules that are easy to get wrong and are therefore explicit here:
 * <ul>
 * <li>A post is never erased. Deleting records WHEN, WHO (account and actor
 * kind) and WHY, keeps the content and media, and reduces the public read to a
 * tombstone that shows only the reason and the restore deadline.</li>
 * <li>The poster may delete only in the first 12 hours of the post's life. An
 * administrator may delete at any age.</li>
 * <li>A deleted post may be restored by an administrator for 24 hours.</li>
 * <li>Only a real change counts as an edit: identical title/body/media is a
 * no-op that leaves the last-edit timestamp and the content revision alone, so
 * it cannot silence a moderation ask.</li>
 * </ul>
 *
 * <p>
 * Identity: the author is the gateway-forwarded X-User-ID, never a body field.
 * Ownership is re-checked here even though every controller checks roles first,
 * because this is the layer that knows who owns the row.
 */
@Slf4j
@Component
public class NewsPostDomain {

    /** Guideline rows shown in the pinned band. */
    private static final int GUIDELINE_BAND_LIMIT = 5;

    /** The poster's own delete window, counted from the ORIGINAL creation. */
    public static final long POSTER_DELETE_WINDOW_MS = 12L * 60 * 60 * 1000;

    /** How long an administrator can undo a deletion. */
    public static final long RESTORE_WINDOW_MS = 24L * 60 * 60 * 1000;

    public static final String DEFAULT_DELETE_REASON_CODE = "INAPPROPRIATE";
    public static final String DEFAULT_DELETE_REASON = "This post was deleted because it was inappropriate.";

    public static final String REASON_CODE_CUSTOM = "CUSTOM";
    public static final String REASON_CODE_MODERATION = "MODERATION_DEADLINE_MISSED";
    public static final String REASON_CODE_ADMIN = "ADMIN_REMOVED";

    private static final int MAX_REASON_LENGTH = 2000;

    @Autowired
    private CoreNewsService coreNewsService;

    @Autowired
    private NewsImageDomain imageDomain;

    @Autowired
    private AuthorProfileDomain authorProfileDomain;

    @Autowired
    private CommentCountClient commentCountClient;

    @Autowired
    private NewsClock clock;

    @Value("${news.max-title-length:300}")
    private int maxTitleLength;

    @Value("${news.max-body-length:10000}")
    private int maxBodyLength;

    @Value("${news.max-media:4}")
    private int maxMedia;

    @Value("${news.max-video-count:1}")
    private int maxVideoCount;

    @Value("${news.max-media-total-bytes:67108864}")
    private long maxMediaTotalBytes;

    // ------------------------------------------------------------------ listing

    /**
     * One legacy keyset feed page. Retained for readers that still send
     * {@code cursor}/{@code limit}; the SPA uses {@link #feedPage}.
     */
    public FeedPage feed(boolean top, String cursor, int limit, String caller) {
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
                throw new ApplicationException("Invalid cursor.", "BAD_CURSOR", 400);
            }
        }

        List<NewsPostEntity> rows = coreNewsService.findFeedPage(top, cursorTime, cursorScore, cursorId, limit);
        List<NewsPostEntity> guidelines = cursor == null || cursor.isBlank()
                ? coreNewsService.findGuidelines(GUIDELINE_BAND_LIMIT)
                : List.of();

        List<PostView> posts = enrich(toViews(rows), caller, false, caller != null && !caller.isBlank());
        List<PostView> pinned = enrich(toViews(guidelines), null, false, false);

        String nextCursor = null;
        if (rows.size() == limit) {
            NewsPostEntity last = rows.get(rows.size() - 1);
            long head = top ? last.getScore() : last.getCreatedAt().getTime();
            nextCursor = head + ":" + last.getId();
        }
        return new FeedPage(pinned, posts, nextCursor);
    }

    /**
     * One numbered page of the feed. {@code page} is 1-based; the totals come
     * from the backend so the local (client-side) search cannot shrink them.
     */
    public PostPage feedPage(boolean top, int page, int size, String caller, boolean isAdmin,
            boolean canAuthor) {
        List<NewsPostEntity> rows = coreNewsService.findNewsPage(top, page, size);
        long total = coreNewsService.countLiveNews();
        List<NewsPostEntity> guidelines = page == 1 ? coreNewsService.findGuidelines(GUIDELINE_BAND_LIMIT)
                : List.of();

        List<PostView> posts = enrich(toViews(rows), caller, isAdmin, canAuthor);
        List<PostView> pinned = enrich(toViews(guidelines), caller, isAdmin, canAuthor);

        long pages = size <= 0 ? 0 : (total + size - 1) / size;
        return new PostPage(pinned, posts, page, size, total,
                pages > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) pages);
    }

    public PostView detail(String uuid, String caller) {
        return detail(uuid, caller, false, caller != null && !caller.isBlank());
    }

    public PostView detail(String uuid, String caller, boolean isAdmin, boolean canAuthor) {
        NewsPostEntity post = requirePost(uuid);
        return detailOf(post, caller, isAdmin, canAuthor);
    }

    /**
     * Batch view mapping for the management listing: one enrichment pass for a
     * whole page instead of one detail() call per row (twenty rows would
     * otherwise cost a hundred queries).
     */
    public List<PostView> adminViews(List<NewsPostEntity> rows) {
        return enrich(toViews(rows), null, true, true);
    }

    // ------------------------------------------------------------------ writing

    /**
     * Legacy creation entry point (images only). Kept because the historical
     * call path and its tests use it; it now runs through the same media path
     * so there is exactly one creation implementation.
     */
    public PostView create(PostType type, String rawTitle, String rawBody,
            List<ImageUploadPayload> uploads, String authorUsername) {
        List<MediaUploadPayload> media = uploads == null ? List.of()
                : uploads.stream()
                        .map(upload -> new MediaUploadPayload(upload.bytes(), upload.fileName(),
                                upload.contentType()))
                        .toList();
        CreatePostRequest request = new CreatePostRequest();
        request.setTitle(rawTitle);
        request.setBody(rawBody);
        return createPost(type, request, media, authorUsername);
    }

    /**
     * Posts a NEWS or GUIDELINE row with 0..N attachments. The type is decided
     * by the route the caller came in on (admin endpoints create GUIDELINEs),
     * never by a body field.
     */
    public PostView createPost(PostType type, CreatePostRequest request,
            List<MediaUploadPayload> uploads, String authorUsername) {
        if (authorUsername == null || authorUsername.isBlank()) {
            throw new ApplicationException("Authentication is required.", "UNAUTHENTICATED", 401);
        }
        if (type == null) {
            throw new IllegalArgumentException("Unknown post type.");
        }
        String title = validateTitle(request == null ? null : request.getTitle());
        String body = validateBody(request == null ? null : request.getBody());
        List<MediaUploadPayload> files = uploads == null ? List.of() : uploads;

        List<MediaModel> stored = storeAll(files);
        validateAggregate(List.of(), stored);

        Timestamp now = clock.now();
        NewsPostEntity entity = new NewsPostEntity();
        entity.setUuid(UUID.randomUUID().toString());
        entity.setPostType(type.name());
        entity.setTitle(title);
        entity.setBody(body);
        entity.setAuthorUsername(authorUsername);
        entity.setAuthorDisplayName(truncate(authorProfileDomain.resolveDisplayName(authorUsername), 255));
        entity.setDeleted(false);
        entity.setCreatedAt(now);
        entity.setVersion(0L);
        entity.setContentRevision(0);
        entity.setLastEditedBy(authorUsername);
        NewsPostEntity saved;
        try {
            saved = coreNewsService.createPost(entity, stored,
                    "created as " + type + " with " + stored.size() + " attachment(s)");
        } catch (RuntimeException e) {
            stored.forEach(model -> imageDomain.discard(model.getStorageKey()));
            throw e;
        }
        log.info("News post {} ({}) created by {} with {} media",
                saved.getUuid(), type, authorUsername, stored.size());
        return detailOf(saved, authorUsername, false, true);
    }

    /**
     * Legacy title/body edit; media is preserved and the current version is used.
     */
    public PostView edit(String uuid, String rawTitle, String rawBody, String callerUsername) {
        return editPost(uuid, rawTitle, rawBody, callerUsername, ActorKind.AUTHOR, null,
                null, null);
    }

    /**
     * The real edit. {@code retainedMediaUuids} is the client's desired order of
     * EXISTING attachments; {@code newUploads} are appended after them. A null
     * retention list means "keep every attachment as it is" (the legacy JSON
     * edit shape), which is why an old client cannot accidentally wipe media.
     */
    public PostView editPost(String uuid, String rawTitle, String rawBody, String caller,
            ActorKind actorKind, Long expectedVersion, List<String> retainedMediaUuids,
            List<MediaUploadPayload> newUploads) {
        NewsPostEntity post = requirePost(uuid);
        requireChangePermission(post, caller, actorKind);
        // An administrator who is also the ORIGINAL AUTHOR acts as that poster:
        // their edit has to count as compliance, otherwise the plan's "poster
        // edit" rule would never fire for an admin's own post.
        ActorKind effectiveKind = caller != null && caller.equals(post.getAuthorUsername())
                ? ActorKind.AUTHOR
                : actorKind;
        if (post.isDeleted()) {
            throw new ApplicationException("This post was deleted.", "POST_DELETED", 410);
        }
        String title = validateTitle(rawTitle);
        String body = validateBody(rawBody);
        List<NewsMediaEntity> active = coreNewsService.findActiveMedia(post.getId());
        List<String> retained = retainedMediaUuids == null
                ? active.stream().map(NewsMediaEntity::getUuid).toList()
                : retainedMediaUuids.stream().filter(Objects::nonNull).toList();
        List<MediaUploadPayload> files = newUploads == null ? List.of() : newUploads;

        boolean textChanged = !title.equals(post.getTitle()) || !Objects.equals(body, post.getBody());
        boolean membershipChanged = !retained.equals(active.stream().map(NewsMediaEntity::getUuid).toList());
        if (!textChanged && !membershipChanged && files.isEmpty()) {
            // A no-op save is not an edit: it must not touch edited_at, must not
            // bump the content revision and therefore must not satisfy a request.
            return detailOf(post, caller, isAdmin(actorKind), true);
        }

        List<MediaModel> stored = storeAll(files);
        try {
            validateAggregate(active.stream().filter(row -> retained.contains(row.getUuid())).toList(),
                    stored);
        } catch (RuntimeException e) {
            stored.forEach(model -> imageDomain.discard(model.getStorageKey()));
            throw e;
        }

        NewsPostEntity updated;
        try {
            updated = coreNewsService.applyEdit(post.getId(), title, body, caller, effectiveKind,
                    expectedVersion, retained, stored,
                    "content revised by " + effectiveKind.name().toLowerCase(java.util.Locale.ROOT));
        } catch (RuntimeException e) {
            // The row never changed, so these bytes are orphans: remove them.
            stored.forEach(model -> imageDomain.discard(model.getStorageKey()));
            throw e;
        }
        return detailOf(updated, caller, isAdmin(actorKind), true);
    }

    /** Legacy delete: the poster's own action with the default reason. */
    public void delete(String uuid, String callerUsername) {
        deletePost(uuid, callerUsername, ActorKind.AUTHOR, DEFAULT_DELETE_REASON,
                DEFAULT_DELETE_REASON_CODE, null);
    }

    /**
     * Soft delete with a reason. Repeated deletion is idempotent and never
     * restarts the restore window; the first reason wins.
     */
    public PostView deletePost(String uuid, String caller, ActorKind actorKind, String rawReason,
            String reasonCode, Long expectedVersion) {
        NewsPostEntity post = requirePost(uuid);
        requireChangePermission(post, caller, actorKind);
        if (post.isDeleted()) {
            return detailOf(post, caller, isAdmin(actorKind), true);
        }
        Timestamp now = clock.now();
        if (actorKind == ActorKind.AUTHOR) {
            long deadline = post.getCreatedAt().getTime() + POSTER_DELETE_WINDOW_MS;
            if (now.getTime() >= deadline) {
                throw new ApplicationException(
                        "A post can only be deleted within 12 hours of being published.",
                        "DELETE_WINDOW_CLOSED", 409);
            }
        }
        String reason = normalizeReason(rawReason);
        String code = reasonCode == null || reasonCode.isBlank()
                ? (DEFAULT_DELETE_REASON.equals(reason) ? DEFAULT_DELETE_REASON_CODE : REASON_CODE_CUSTOM)
                : reasonCode;
        NewsPostEntity updated = coreNewsService.applyDelete(post.getId(), caller, actorKind, reason, code,
                expectedVersion);
        log.info("News post {} deleted by {} ({})", post.getUuid(), caller, actorKind);
        return detailOf(updated, caller, isAdmin(actorKind), true);
    }

    /**
     * Undo a deletion inside the 24 hour window.
     *
     * <p>
     * The window is measured from the DELETION, not from creation, and legacy
     * rows without a deletion timestamp are refused rather than given a fresh
     * window they never earned.
     */
    public PostView restore(String uuid, String admin, int deletionGeneration, Long expectedVersion) {
        NewsPostEntity post = requirePost(uuid);
        if (admin == null || admin.isBlank()) {
            throw new ApplicationException("Authentication is required.", "UNAUTHENTICATED", 401);
        }
        if (!post.isDeleted()) {
            throw new ApplicationException("This post is not deleted.", "NOT_DELETED", 409);
        }
        if (post.getDeletedAt() == null) {
            throw new ApplicationException(
                    "This post was deleted before deletions kept their reason; it cannot be restored.",
                    "LEGACY_DELETION", 409);
        }
        long until = post.getDeletedAt().getTime() + RESTORE_WINDOW_MS;
        if (clock.nowMillis() >= until) {
            throw new ApplicationException(
                    "A deleted post can only be restored within 24 hours.", "RESTORE_WINDOW_CLOSED", 409);
        }
        NewsPostEntity updated = coreNewsService.applyRestore(post.getId(), admin, deletionGeneration,
                expectedVersion);
        log.info("News post {} restored by {}", post.getUuid(), admin);
        return detailOf(updated, admin, true, true);
    }

    /**
     * One share click counted after the client copied the link. Public by
     * design (the copy works for anonymous readers too); v1 accepts that the
     * counter counts clicks, not unique humans.
     */
    public int share(String uuid) {
        NewsPostEntity post = requirePost(uuid);
        if (post.isDeleted()) {
            throw new ApplicationException("This post was deleted.", "POST_DELETED", 404);
        }
        return coreNewsService.incrementShare(post.getId()).getShareCount();
    }

    // ---------------------------------------------------------------- enrichment

    private PostView detailOf(NewsPostEntity post, String caller, boolean isAdmin, boolean canAuthor) {
        return enrich(List.of(toView(post)), caller, isAdmin, canAuthor).get(0);
    }

    /**
     * Adds media, the viewer's votes, live comment counts, the open moderation
     * ask and this caller's capabilities to a batch of views. Comment counts
     * come from comment-app best effort (0 when unreachable); votes only when a
     * caller is known.
     */
    private List<PostView> enrich(List<PostView> views, String caller, boolean isAdmin,
            boolean canAuthor) {
        if (views.isEmpty()) {
            return views;
        }
        List<Long> ids = views.stream().map(PostView::getId).toList();
        Map<Long, List<MediaView>> mediaByPost = CoreNewsService
                .groupByPost(coreNewsService.findActiveMedia(ids));

        Map<Long, Integer> myVotes = new HashMap<>();
        if (caller != null && !caller.isBlank()) {
            for (NewsVoteEntity vote : coreNewsService.findMyVotes(caller, ids)) {
                myVotes.put(vote.getPostId(), vote.getVote());
            }
        }

        Map<Long, NewsModerationRequestEntity> pendingByPost = new HashMap<>();
        for (NewsModerationRequestEntity request : coreNewsService.findPendingRequests(ids)) {
            pendingByPost.put(request.getPostId(), request);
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
            List<MediaView> media = mediaByPost.getOrDefault(view.getId(), List.of());
            view.setMedia(media);
            view.setImages(media.stream()
                    .filter(item -> item.getKind() == MediaKind.IMAGE)
                    .map(NewsPostDomain::toImageView)
                    .toList());
            view.setMyVote(myVotes.get(view.getId()));
            view.setCommentCount(counts.getOrDefault(
                    commentTargetType(view.getType()) + ":" + view.getUuid(), 0L));
            applyCapabilities(view, caller, isAdmin, canAuthor, pendingByPost.get(view.getId()));
        }
        return views;
    }

    /**
     * What THIS caller may do, decided from the row plus server time. The
     * browser renders buttons from these flags instead of re-deriving windows
     * from timestamps, which is what keeps the two from disagreeing.
     */
    private void applyCapabilities(PostView view, String caller, boolean isAdmin, boolean canAuthor,
            NewsModerationRequestEntity pending) {
        boolean isAuthor = caller != null && !caller.isBlank()
                && caller.equals(view.getAuthorUsername());
        long now = clock.nowMillis();

        if (view.getCreatedAt() != null) {
            view.setPosterDeleteDeadline(new Timestamp(view.getCreatedAt().getTime() + POSTER_DELETE_WINDOW_MS));
        }
        if (view.isDeleted()) {
            if (view.getDeletedAt() != null) {
                view.setRestoreUntil(new Timestamp(view.getDeletedAt().getTime() + RESTORE_WINDOW_MS));
                view.setCanRestore(isAdmin && now < view.getDeletedAt().getTime() + RESTORE_WINDOW_MS);
            }
            view.setCanEdit(false);
            view.setCanDelete(false);
            view.setCanRequestModeration(false);
            view.reduceToTombstone();
            return;
        }

        boolean withinPosterWindow = view.getCreatedAt() != null
                && now < view.getCreatedAt().getTime() + POSTER_DELETE_WINDOW_MS;
        view.setCanEdit(canAuthor && (isAuthor || isAdmin));
        view.setCanDelete(isAdmin || (isAuthor && canAuthor && withinPosterWindow));
        view.setCanRequestModeration(isAdmin && pending == null);
        if (pending != null) {
            view.setPendingRequest(new PendingRequestView(pending.getUuid(), pending.getAction(),
                    pending.getReason(), pending.getRequestedBy(), pending.getDeadlineAt()));
        }
    }

    /**
     * comment-app's generic target for a post's thread: NEWS posts and guidelines.
     */
    private static String commentTargetType(String postType) {
        return PostType.GUIDELINE.name().equals(postType) ? "GUIDELINE" : "POST";
    }

    // ------------------------------------------------------------------ mapping

    private NewsPostEntity requirePost(String uuid) {
        return coreNewsService.findPostByUuid(uuid)
                .orElseThrow(() -> new ApplicationException("Post not found.", "POST_NOT_FOUND", 404));
    }

    /**
     * Ownership rule, checked after the controller's role gate: the poster acts
     * as AUTHOR on their own row, an administrator with an override flag acts as
     * ADMIN on anybody's, and the system acts internally only.
     */
    private static void requireChangePermission(NewsPostEntity post, String caller, ActorKind actorKind) {
        if (caller == null || caller.isBlank()) {
            throw new ApplicationException("Authentication is required.", "UNAUTHENTICATED", 401);
        }
        if (actorKind == ActorKind.SYSTEM) {
            return;
        }
        if (actorKind == ActorKind.AUTHOR && !post.getAuthorUsername().equals(caller)) {
            throw new ApplicationException("Only the author can change their post.",
                    "NOT_OWNER", 403);
        }
        // ADMIN may act on any post (including their own). The role itself was
        // already proven by the gateway and re-checked by the controller.
    }

    private String validateTitle(String rawTitle) {
        String title = rawTitle == null ? "" : rawTitle.trim();
        if (title.isEmpty()) {
            throw new IllegalArgumentException("A title is required.");
        }
        if (title.length() > maxTitleLength) {
            throw new IllegalArgumentException("Title is longer than " + maxTitleLength + " characters.");
        }
        return title;
    }

    private String validateBody(String rawBody) {
        String body = rawBody == null ? "" : rawBody.trim();
        if (body.length() > maxBodyLength) {
            throw new IllegalArgumentException("Body is longer than " + maxBodyLength + " characters.");
        }
        return body.isEmpty() ? null : body;
    }

    private static String normalizeReason(String rawReason) {
        String reason = rawReason == null ? "" : rawReason.trim();
        if (reason.isEmpty()) {
            reason = DEFAULT_DELETE_REASON;
        }
        if (reason.length() > MAX_REASON_LENGTH) {
            throw new IllegalArgumentException(
                    "The reason is longer than " + MAX_REASON_LENGTH + " characters.");
        }
        return reason;
    }

    private List<MediaModel> storeAll(List<MediaUploadPayload> uploads) {
        List<MediaModel> stored = new ArrayList<>(uploads.size());
        try {
            for (MediaUploadPayload upload : uploads) {
                stored.add(imageDomain.storeMedia(upload.bytes(), upload.fileName(), upload.contentType()));
            }
        } catch (RuntimeException e) {
            stored.forEach(model -> imageDomain.discard(model.getStorageKey()));
            throw e;
        }
        return stored;
    }

    /**
     * Final count/kind/size gate. Runs after staging so the declared kind of a
     * new upload is known, and compensates by discarding the staged files when
     * it refuses.
     */
    private void validateAggregate(List<NewsMediaEntity> retainedRows, List<MediaModel> stored) {
        int count = retainedRows.size() + stored.size();
        if (count > maxMedia) {
            throw new ApplicationException("At most " + maxMedia + " attachments per post.",
                    "MEDIA_LIMIT", 400);
        }
        long videos = retainedRows.stream().filter(row -> MediaKind.VIDEO.name().equals(row.getKind())).count()
                + stored.stream().filter(model -> model.getKind() == MediaKind.VIDEO).count();
        if (videos > maxVideoCount) {
            throw new ApplicationException("At most " + maxVideoCount + " video per post.",
                    "VIDEO_LIMIT", 400);
        }
        long total = retainedRows.stream().mapToLong(NewsMediaEntity::getSizeBytes).sum()
                + stored.stream().mapToLong(MediaModel::getSizeBytes).sum();
        if (total > maxMediaTotalBytes) {
            throw new ApplicationException(
                    "The attachments are larger than the " + (maxMediaTotalBytes / (1024 * 1024)) + " MB limit.",
                    "MEDIA_TOTAL_LIMIT", 413);
        }
    }

    private static boolean isAdmin(ActorKind actorKind) {
        return actorKind == ActorKind.ADMIN;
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
        view.setVersion(entity.getVersion());
        view.setContentRevision(entity.getContentRevision());
        view.setLastEditedBy(entity.getLastEditedBy());
        view.setDeletedAt(entity.getDeletedAt());
        view.setDeletedBy(entity.getDeletedBy());
        view.setDeletedActorKind(entity.getDeletedActorKind());
        view.setDeletionReason(entity.getDeletionReason());
        view.setDeletionReasonCode(entity.getDeletionReasonCode());
        view.setDeletionGeneration(entity.getDeletionGeneration());
        view.setMedia(List.of());
        view.setImages(List.of());
        return view;
    }

    private static ImageView toImageView(MediaView media) {
        ImageView view = new ImageView();
        view.setUuid(media.getUuid());
        view.setOrdinal(media.getOrdinal());
        view.setFileName(media.getFileName());
        view.setMimeType(media.getMimeType());
        view.setSizeBytes(media.getSizeBytes());
        view.setWidthPx(media.getWidthPx());
        view.setHeightPx(media.getHeightPx());
        return view;
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
