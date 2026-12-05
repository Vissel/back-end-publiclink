package com.qrpublic.apartment.news.core.service;

import com.qrpublic.apartment.news.core.model.ActorKind;
import com.qrpublic.apartment.news.core.model.MediaKind;
import com.qrpublic.apartment.news.core.model.MediaModel;
import com.qrpublic.apartment.news.core.model.MediaView;
import com.qrpublic.apartment.news.core.model.ModerationAction;
import com.qrpublic.apartment.news.core.model.ModerationStatus;
import com.qrpublic.apartment.news.entity.NewsImageEntity;
import com.qrpublic.apartment.news.entity.NewsMediaEntity;
import com.qrpublic.apartment.news.entity.NewsModerationRequestEntity;
import com.qrpublic.apartment.news.entity.NewsOutboxEntity;
import com.qrpublic.apartment.news.entity.NewsPostEntity;
import com.qrpublic.apartment.news.entity.NewsPostEventEntity;
import com.qrpublic.apartment.news.entity.NewsVoteEntity;
import com.qrpublic.apartment.news.exception.ApplicationException;
import com.qrpublic.apartment.news.repository.NewsImageRepository;
import com.qrpublic.apartment.news.repository.NewsMediaRepository;
import com.qrpublic.apartment.news.repository.NewsModerationRequestRepository;
import com.qrpublic.apartment.news.repository.NewsOutboxRepository;
import com.qrpublic.apartment.news.repository.NewsPostEventRepository;
import com.qrpublic.apartment.news.repository.NewsPostRepository;
import com.qrpublic.apartment.news.repository.NewsVoteRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Transactional data access AND the mutation orchestrator of the news module.
 *
 * <p>
 * Reads return detached entities (all needed columns are simple fields; media
 * is fetched per page in one query, so no lazy association is ever traversed).
 *
 * <p>
 * Writes go further on purpose. A single post mutation touches the post row,
 * its media rows, its moderation request, the append-only event log and the
 * delivery outbox, and the plan's rule is that those either all commit or none
 * do. Keeping each of them in its own small repository transaction (the
 * previous arrangement) meant a crash between any two of them left a request
 * without an audit row, or an edit that did not release the request that
 * allowed it. Every method below is therefore one transaction, and every one
 * of them takes the post row lock FIRST.
 */
@Slf4j
@Service
public class CoreNewsService {

    @Autowired
    private NewsPostRepository postRepository;

    @Autowired
    private NewsVoteRepository voteRepository;

    @Autowired
    private NewsImageRepository imageRepository;

    @Autowired
    private NewsMediaRepository mediaRepository;

    @Autowired
    private NewsModerationRequestRepository requestRepository;

    @Autowired
    private NewsPostEventRepository eventRepository;

    @Autowired
    private NewsOutboxRepository outboxRepository;

    @Autowired
    private NewsClock clock;

    // -------------------------------------------------------------------- reads

    @Transactional(readOnly = true)
    public Optional<NewsPostEntity> findPostByUuid(String uuid) {
        if (uuid == null || uuid.isBlank()) {
            return Optional.empty();
        }
        return postRepository.findByUuid(uuid);
    }

    @Transactional(readOnly = true)
    public List<NewsPostEntity> findPostsByIds(List<Long> ids) {
        return ids.isEmpty() ? List.of() : postRepository.findAllById(ids);
    }

    @Transactional(readOnly = true)
    public Optional<NewsPostEntity> findById(Long id) {
        return id == null ? Optional.empty() : postRepository.findById(id);
    }

    /** One legacy keyset feed page; cursor parts are null for the first page. */
    @Transactional(readOnly = true)
    public List<NewsPostEntity> findFeedPage(boolean top, Timestamp cursorTime, Integer cursorScore,
            Long cursorId, int limit) {
        PageRequest page = PageRequest.of(0, limit);
        if (cursorTime == null && cursorScore == null) {
            return top ? postRepository.findFirstPageTop(page) : postRepository.findFirstPageNew(page);
        }
        if (top) {
            return postRepository.findNextPageTop(cursorScore == null ? 0 : cursorScore,
                    cursorId == null ? 0L : cursorId, page);
        }
        return postRepository.findNextPageNew(cursorTime == null ? new Timestamp(0) : cursorTime,
                cursorId == null ? 0L : cursorId, page);
    }

    /**
     * One numbered page of live NEWS rows. {@code page} is 1-based on the wire;
     * the offset conversion happens here so no caller can forget it.
     */
    @Transactional(readOnly = true)
    public List<NewsPostEntity> findNewsPage(boolean top, int page, int size) {
        PageRequest request = PageRequest.of(Math.max(0, page - 1), size);
        return top ? postRepository.findFirstPageTop(request) : postRepository.findFirstPageNew(request);
    }

    @Transactional(readOnly = true)
    public long countLiveNews() {
        return postRepository.countLiveNews();
    }

    @Transactional(readOnly = true)
    public List<NewsPostEntity> findGuidelines(int limit) {
        return postRepository.findGuidelines(PageRequest.of(0, limit));
    }

    @Transactional(readOnly = true)
    public List<NewsPostEntity> findAdminPage(String typeFilter, String authorFilter,
            String deletedFilter, int page, int size) {
        return postRepository.findAdminPage(blankIfEmpty(typeFilter), blankIfEmpty(authorFilter),
                deletedFilter == null || deletedFilter.isBlank() ? "ALL" : deletedFilter.toUpperCase(),
                PageRequest.of(Math.max(0, page - 1), size));
    }

    @Transactional(readOnly = true)
    public long countAdminPage(String typeFilter, String authorFilter, String deletedFilter) {
        return postRepository.countAdminPage(blankIfEmpty(typeFilter), blankIfEmpty(authorFilter),
                deletedFilter == null || deletedFilter.isBlank() ? "ALL" : deletedFilter.toUpperCase());
    }

    @Transactional
    public NewsPostEntity savePost(NewsPostEntity entity) {
        return postRepository.saveAndFlush(entity);
    }

    /**
     * The vote delta move plus the tallies' reload. The reload happens AFTER
     * the bulk update precisely because the update cleared the persistence
     * context — reading the entity any earlier returns stale counts.
     */
    @Transactional
    public NewsPostEntity applyVoteDeltas(Long postId, int dUp, int dDown, int dScore) {
        postRepository.applyVoteDeltas(postId, dUp, dDown, dScore);
        return postRepository.findById(postId).orElseThrow();
    }

    @Transactional
    public NewsPostEntity incrementShare(Long postId) {
        postRepository.incrementShare(postId);
        return postRepository.findById(postId).orElseThrow();
    }

    @Transactional(readOnly = true)
    public Optional<NewsVoteEntity> findVote(Long postId, String username) {
        if (username == null || username.isBlank()) {
            return Optional.empty();
        }
        return voteRepository.findByPostIdAndUsername(postId, username);
    }

    /** The viewer's vote values on one page of posts, as (postId, vote) rows. */
    @Transactional(readOnly = true)
    public List<NewsVoteEntity> findMyVotes(String username, List<Long> postIds) {
        if (username == null || username.isBlank() || postIds.isEmpty()) {
            return List.of();
        }
        return voteRepository.findByUsernameAndPostIdIn(username, postIds);
    }

    @Transactional
    public NewsVoteEntity saveVote(NewsVoteEntity entity) {
        return voteRepository.saveAndFlush(entity);
    }

    @Transactional
    public void deleteVote(NewsVoteEntity entity) {
        voteRepository.delete(entity);
        voteRepository.flush();
    }

    // -------------------------------------------------------------------- media

    @Transactional(readOnly = true)
    public List<NewsMediaEntity> findActiveMedia(List<Long> postIds) {
        return postIds.isEmpty() ? List.of()
                : mediaRepository.findByPostIdInAndActiveTrueOrderByPostIdAscOrdinalAsc(postIds);
    }

    @Transactional(readOnly = true)
    public List<NewsMediaEntity> findActiveMedia(Long postId) {
        return mediaRepository.findByPostIdAndActiveTrueOrderByOrdinalAsc(postId);
    }

    @Transactional(readOnly = true)
    public List<NewsMediaEntity> findAllMedia(Long postId) {
        return mediaRepository.findByPostIdOrderByOrdinalAsc(postId);
    }

    @Transactional(readOnly = true)
    public Optional<NewsMediaEntity> findMediaByUuid(String uuid) {
        if (uuid == null || uuid.isBlank()) {
            return Optional.empty();
        }
        return mediaRepository.findByUuid(uuid);
    }

    @Transactional(readOnly = true)
    public long countActiveMedia(Long postId) {
        return mediaRepository.countByPostIdAndActiveTrue(postId);
    }

    /** Legacy image-row lookup, kept for the /image/{uuid} URL alias. */
    @Transactional(readOnly = true)
    public Optional<NewsImageEntity> findImageByUuid(String uuid) {
        if (uuid == null || uuid.isBlank()) {
            return Optional.empty();
        }
        return imageRepository.findByUuid(uuid);
    }

    // ------------------------------------------------------------- mutations

    /**
     * Creates a post together with its media rows and the CREATED audit row in
     * ONE transaction, so a failure in the media insert cannot leave a post
     * that claims attachments it does not have.
     */
    @Transactional
    public NewsPostEntity createPost(NewsPostEntity post, List<MediaModel> media, String eventDetail) {
        NewsPostEntity saved = postRepository.saveAndFlush(post);
        Timestamp now = post.getCreatedAt() == null ? clock.now() : post.getCreatedAt();
        int ordinal = 0;
        for (MediaModel model : media) {
            mediaRepository.save(toMediaEntity(saved.getId(), model, ordinal++, now));
        }
        recordEvent(saved.getId(), "CREATED", saved.getAuthorUsername(), ActorKind.AUTHOR,
                eventDetail, now);
        return saved;
    }

    /**
     * The guarded content edit: title/body, media membership and order, the
     * audit row, and — when the ORIGINAL AUTHOR is the actor — the release of
     * the post's pending EDIT request, all in one transaction.
     *
     * @throws ApplicationException 409 when the post moved on (stale version),
     *                              410 when it is deleted.
     */
    @Transactional
    public NewsPostEntity applyEdit(Long postId, String title, String body, String actor,
            ActorKind actorKind, Long expectedVersion, List<String> retainedMediaUuids,
            List<MediaModel> newMedia, String eventDetail) {
        NewsPostEntity post = postRepository.lockById(postId)
                .orElseThrow(() -> new ApplicationException("Post not found.", 404));
        if (post.isDeleted()) {
            throw new ApplicationException("This post was deleted.", "POST_DELETED", 410);
        }
        if (expectedVersion != null && post.getVersion() != expectedVersion) {
            throw new ApplicationException(
                    "This post changed since you opened it. Reload and try again.", "STALE_VERSION", 409);
        }
        Timestamp now = clock.now();
        int updated = postRepository.updateContent(post.getId(), title, body, actor, now,
                post.getVersion());
        if (updated == 0) {
            throw new ApplicationException(
                    "This post changed since you opened it. Reload and try again.", "STALE_VERSION", 409);
        }

        // Media membership/order. Retained uuids must belong to THIS post and be
        // active; anything else is a client error, not a silent no-op.
        List<NewsMediaEntity> active = mediaRepository.findByPostIdAndActiveTrueOrderByOrdinalAsc(postId);
        Set<String> known = new HashSet<>();
        for (NewsMediaEntity row : active) {
            known.add(row.getUuid());
        }
        LinkedHashSet<String> retained = new LinkedHashSet<>(
                retainedMediaUuids == null ? List.of() : retainedMediaUuids);
        retained.remove(null);
        for (String uuid : retained) {
            if (!known.contains(uuid)) {
                throw new ApplicationException("An attachment does not belong to this post.", 400);
            }
        }
        for (NewsMediaEntity row : active) {
            if (!retained.contains(row.getUuid())) {
                mediaRepository.detach(postId, row.getUuid(), now);
            }
        }
        int ordinal = 0;
        for (String uuid : retained) {
            mediaRepository.reorder(postId, uuid, ordinal++);
        }
        for (MediaModel model : newMedia) {
            mediaRepository.save(toMediaEntity(postId, model, ordinal++, now));
        }

        recordEvent(postId, "EDITED", actor, actorKind, eventDetail, now);
        releaseRequestAfterEdit(post, actor, actorKind, now);
        return postRepository.findById(postId).orElseThrow();
    }

    /**
     * Soft delete with reason, actor kind, event, and the fate of any pending
     * moderation request — one transaction, one row lock.
     *
     * <p>
     * Repeated deletion is idempotent by design: the first delete owns the
     * reason, the deletion clock and therefore the restore window; a second
     * call must not extend it.
     */
    @Transactional
    public NewsPostEntity applyDelete(Long postId, String actor, ActorKind actorKind, String reason,
            String reasonCode, Long expectedVersion) {
        NewsPostEntity post = postRepository.lockById(postId)
                .orElseThrow(() -> new ApplicationException("Post not found.", 404));
        if (post.isDeleted()) {
            return post;
        }
        if (expectedVersion != null && post.getVersion() != expectedVersion) {
            throw new ApplicationException(
                    "This post changed since you opened it. Reload and try again.", "STALE_VERSION", 409);
        }
        Timestamp now = clock.now();
        int updated = postRepository.markDeleted(postId, actor, actorKind.name(), reason, reasonCode,
                now, post.getVersion());
        if (updated == 0) {
            throw new ApplicationException(
                    "This post changed since you opened it. Reload and try again.", "STALE_VERSION", 409);
        }
        recordEvent(postId, "DELETED", actor, actorKind, reason, now);
        releaseRequestAfterDelete(postId, actor, actorKind, now);
        return postRepository.findById(postId).orElseThrow();
    }

    /**
     * Reverses a soft delete while the 24 hour window is open. The deletion
     * generation and the expected version both have to match, so a restore
     * cannot land on a different deletion than the one the admin saw.
     */
    @Transactional
    public NewsPostEntity applyRestore(Long postId, String actor, int deletionGeneration,
            Long expectedVersion) {
        NewsPostEntity post = postRepository.lockById(postId)
                .orElseThrow(() -> new ApplicationException("Post not found.", 404));
        if (!post.isDeleted()) {
            throw new ApplicationException("This post is not deleted.", "NOT_DELETED", 409);
        }
        if (post.getDeletionGeneration() != deletionGeneration) {
            throw new ApplicationException("This post was deleted again after you loaded it.",
                    "DELETION_CHANGED", 409);
        }
        if (expectedVersion != null && post.getVersion() != expectedVersion) {
            throw new ApplicationException(
                    "This post changed since you loaded it. Reload and try again.", "STALE_VERSION", 409);
        }
        int updated = postRepository.restore(postId, deletionGeneration, post.getVersion());
        if (updated == 0) {
            throw new ApplicationException("This post changed since you loaded it.", "STALE_VERSION",
                    409);
        }
        recordEvent(postId, "RESTORED", actor, ActorKind.ADMIN, "restored by " + actor, clock.now());
        return postRepository.findById(postId).orElseThrow();
    }

    // ------------------------------------------------------------- moderation

    @Transactional(readOnly = true)
    public Optional<NewsModerationRequestEntity> findPendingRequest(Long postId) {
        return requestRepository.findByPostIdAndStatus(postId, ModerationStatus.PENDING.name());
    }

    /** The open request of each post on one page, in a single query. */
    @Transactional(readOnly = true)
    public List<NewsModerationRequestEntity> findPendingRequests(List<Long> postIds) {
        return postIds.isEmpty() ? List.of()
                : requestRepository.findByPostIdInAndStatus(postIds, ModerationStatus.PENDING.name());
    }

    @Transactional(readOnly = true)
    public Optional<NewsModerationRequestEntity> findRequestByUuid(String uuid) {
        return uuid == null || uuid.isBlank() ? Optional.empty() : requestRepository.findByUuid(uuid);
    }

    @Transactional(readOnly = true)
    public Optional<NewsModerationRequestEntity> findRequestByKey(String requestedBy, String key) {
        if (key == null || key.isBlank()) {
            return Optional.empty();
        }
        return requestRepository.findByRequestedByAndIdempotencyKey(requestedBy, key);
    }

    @Transactional(readOnly = true)
    public List<NewsModerationRequestEntity> findRequestsForPost(Long postId) {
        return requestRepository.findByPostIdOrderByCreatedAtDescIdDesc(postId);
    }

    @Transactional(readOnly = true)
    public List<NewsModerationRequestEntity> findDueRequests(int limit) {
        return requestRepository.findDue(clock.now(), PageRequest.of(0, limit));
    }

    @Transactional(readOnly = true)
    public List<NewsModerationRequestEntity> findPendingForAuthor(String author, int page, int size) {
        return requestRepository.findPendingForAuthor(author, PageRequest.of(Math.max(0, page - 1), size));
    }

    @Transactional(readOnly = true)
    public long countPendingForAuthor(String author) {
        return requestRepository.countPendingForAuthor(author);
    }

    @Transactional(readOnly = true)
    public List<NewsModerationRequestEntity> findAdminRequests(String statusFilter, String actionFilter,
            int page, int size) {
        return requestRepository.findAdminPage(blankIfEmpty(statusFilter), blankIfEmpty(actionFilter),
                PageRequest.of(Math.max(0, page - 1), size));
    }

    @Transactional(readOnly = true)
    public long countAdminRequests(String statusFilter, String actionFilter) {
        return requestRepository.countAdminPage(blankIfEmpty(statusFilter), blankIfEmpty(actionFilter));
    }

    /**
     * Creates the request, its audit row and its delivery outbox row together.
     * The unique pending slot is the second line of defence behind the lock, so
     * two admins pressing "request" at the same time cannot both win.
     */
    @Transactional
    public NewsModerationRequestEntity createRequest(Long postId, ModerationAction action,
            String reason, String requestedBy, Timestamp deadlineAt, Long expectedVersion,
            String idempotencyKey, String requestUuid, String outboxPayload) {
        NewsPostEntity post = postRepository.lockById(postId)
                .orElseThrow(() -> new ApplicationException("Post not found.", 404));
        if (post.isDeleted()) {
            throw new ApplicationException("This post was deleted.", "POST_DELETED", 410);
        }
        if (expectedVersion != null && post.getVersion() != expectedVersion) {
            throw new ApplicationException(
                    "This post changed since you opened it. Reload and try again.", "STALE_VERSION", 409);
        }
        Optional<NewsModerationRequestEntity> current = requestRepository
                .findByPostIdAndStatus(postId, ModerationStatus.PENDING.name());
        if (current.isPresent()) {
            throw new ApplicationException(
                    "This post already has a pending request.", "PENDING_REQUEST", 409);
        }
        Timestamp now = clock.now();
        NewsModerationRequestEntity request = new NewsModerationRequestEntity();
        request.setUuid(requestUuid == null || requestUuid.isBlank()
                ? UUID.randomUUID().toString()
                : requestUuid);
        request.setPostId(postId);
        request.setAction(action.name());
        request.setReason(reason);
        request.setRequestedBy(requestedBy);
        request.setDeadlineAt(deadlineAt);
        request.setCreatedAt(now);
        request.setStatus(ModerationStatus.PENDING.name());
        request.setBaselineContentRevision(post.getContentRevision());
        request.setBaselinePostVersion(post.getVersion());
        request.setPendingKey(postId);
        request.setIdempotencyKey(blankIfNull(idempotencyKey));
        NewsModerationRequestEntity saved = requestRepository.saveAndFlush(request);

        recordEvent(postId, "MODERATION_REQUESTED", requestedBy, ActorKind.ADMIN,
                action.name() + " requested by " + requestedBy + ": " + reason, now);
        enqueueOutbox("NEWS_MODERATION_REQUESTED", outboxPayload, now);
        return saved;
    }

    /**
     * Closes one pending request. Returns false when it was already closed by
     * somebody else, which is the caller's signal to re-read instead of
     * overwrite.
     */
    @Transactional
    public boolean closeRequest(Long requestId, ModerationStatus status, String completedBy,
            ActorKind actorKind, String note, Timestamp executedAt) {
        Timestamp now = clock.now();
        return requestRepository.close(requestId, status.name(), completedBy, actorKind.name(),
                now, note, executedAt) > 0;
    }

    /**
     * The deadline worker's transaction for ONE request: lock the post, delete
     * it if it is still live, close the request, write the audit row. Returns
     * true when this call acted (so the worker can stop scanning it).
     */
    @Transactional
    public boolean enforceDeadline(Long requestId) {
        NewsModerationRequestEntity request = requestRepository.findById(requestId).orElse(null);
        if (request == null || !ModerationStatus.PENDING.name().equals(request.getStatus())) {
            return false;
        }
        Timestamp now = clock.now();
        if (request.getDeadlineAt() != null && request.getDeadlineAt().after(now)) {
            return false;
        }
        NewsPostEntity post = postRepository.lockById(request.getPostId()).orElse(null);
        if (post != null && !post.isDeleted()) {
            int updated = postRepository.markDeleted(post.getId(), "system", ActorKind.SYSTEM.name(),
                    request.getReason(), "MODERATION_DEADLINE_MISSED", now, post.getVersion());
            if (updated > 0) {
                recordEvent(post.getId(), "AUTO_DELETED", "system", ActorKind.SYSTEM,
                        "deadline reached with no action: " + request.getAction(), now);
            }
        }
        return requestRepository.close(requestId, ModerationStatus.AUTO_DELETED.name(), "system",
                ActorKind.SYSTEM.name(), now, "deadline reached", now) > 0;
    }

    /**
     * Closes the pending request when a post is deleted. A poster's own delete
     * fulfils a DELETE ask; every other combination (admin cleanup, system
     * action, an EDIT ask closed by any delete) is a termination and is
     * recorded as such rather than pretending the ask succeeded.
     */
    private void releaseRequestAfterDelete(Long postId, String actor, ActorKind actorKind, Timestamp now) {
        requestRepository.findByPostIdAndStatus(postId, ModerationStatus.PENDING.name())
                .ifPresent(request -> {
                    boolean fulfilledDelete = actorKind == ActorKind.AUTHOR
                            && ModerationAction.DELETE.name().equals(request.getAction());
                    ModerationStatus status = fulfilledDelete
                            ? ModerationStatus.FULFILLED_DELETE
                            : ModerationStatus.TERMINATED_BY_DELETE;
                    requestRepository.close(request.getId(), status.name(), actor, actorKind.name(),
                            now, "post deleted", now);
                    recordEvent(postId,
                            fulfilledDelete ? "MODERATION_FULFILLED" : "MODERATION_TERMINATED",
                            actor, actorKind, status.name(), now);
                });
    }

    /** Closes a pending EDIT ask when the ORIGINAL AUTHOR revises the content. */
    private void releaseRequestAfterEdit(NewsPostEntity post, String actor, ActorKind actorKind,
            Timestamp now) {
        if (actorKind != ActorKind.AUTHOR) {
            // An administrator editing somebody else's post does not comply with
            // the ask; the deadline still stands.
            return;
        }
        requestRepository.findByPostIdAndStatus(post.getId(), ModerationStatus.PENDING.name())
                .ifPresent(request -> {
                    if (!ModerationAction.EDIT.name().equals(request.getAction())) {
                        return;
                    }
                    requestRepository.close(request.getId(),
                            ModerationStatus.FULFILLED_EDIT.name(), actor, actorKind.name(), now,
                            "content revised by the poster", now);
                    recordEvent(post.getId(), "MODERATION_FULFILLED", actor, actorKind,
                            "EDIT request fulfilled", now);
                });
    }

    // ---------------------------------------------------------------- audit

    /** Appends one audit row. Public so the moderation/worker paths can use it. */
    @Transactional
    public void recordEvent(Long postId, String eventType, String actorUsername, ActorKind actorKind,
            String detail, Timestamp occurredAt) {
        NewsPostEventEntity event = new NewsPostEventEntity();
        event.setUuid(UUID.randomUUID().toString());
        event.setPostId(postId);
        event.setEventType(eventType);
        event.setActorUsername(actorUsername);
        event.setActorKind(actorKind.name());
        event.setDetail(truncate(detail, 2000));
        event.setOccurredAt(occurredAt == null ? clock.now() : occurredAt);
        eventRepository.save(event);
    }

    @Transactional(readOnly = true)
    public List<NewsPostEventEntity> findEvents(Long postId, int page, int size) {
        return eventRepository.findByPostIdOrderByOccurredAtDescIdDesc(postId,
                PageRequest.of(Math.max(0, page - 1), size));
    }

    @Transactional(readOnly = true)
    public long countEvents(Long postId) {
        return eventRepository.countByPostId(postId);
    }

    // ---------------------------------------------------------------- outbox

    @Transactional
    public NewsOutboxEntity enqueueOutbox(String eventType, String payload, Timestamp now) {
        Timestamp stamp = now == null ? clock.now() : now;
        NewsOutboxEntity row = new NewsOutboxEntity();
        row.setUuid(UUID.randomUUID().toString());
        row.setEventType(eventType);
        row.setPayload(payload == null ? "{}" : payload);
        row.setStatus("PENDING");
        row.setAttempts(0);
        row.setNextAttemptAt(stamp);
        row.setCreatedAt(stamp);
        row.setUpdatedAt(stamp);
        return outboxRepository.save(row);
    }

    @Transactional(readOnly = true)
    public List<NewsOutboxEntity> findDueOutbox(int limit) {
        return outboxRepository.findDue(clock.now(), PageRequest.of(0, limit));
    }

    @Transactional
    public boolean leaseOutbox(Long id, Timestamp leaseUntil) {
        return outboxRepository.lease(id, leaseUntil, clock.now()) > 0;
    }

    @Transactional
    public void markOutboxSent(Long id) {
        Timestamp now = clock.now();
        outboxRepository.findById(id).ifPresent(row -> {
            row.setStatus("SENT");
            row.setAttempts(row.getAttempts() + 1);
            row.setLeaseUntil(null);
            row.setLastError(null);
            row.setUpdatedAt(now);
            outboxRepository.save(row);
        });
    }

    @Transactional
    public void markOutboxFailed(Long id, String error, Timestamp nextAttemptAt, boolean terminal) {
        Timestamp now = clock.now();
        outboxRepository.findById(id).ifPresent(row -> {
            row.setStatus(terminal ? "FAILED" : "PENDING");
            row.setAttempts(row.getAttempts() + 1);
            row.setLeaseUntil(null);
            row.setLastError(truncate(error, 1000));
            row.setNextAttemptAt(nextAttemptAt);
            row.setUpdatedAt(now);
            outboxRepository.save(row);
        });
    }

    // ---------------------------------------------------------------- helpers

    private static NewsMediaEntity toMediaEntity(Long postId, MediaModel model, int ordinal,
            Timestamp now) {
        NewsMediaEntity row = new NewsMediaEntity();
        row.setUuid(UUID.randomUUID().toString());
        row.setPostId(postId);
        row.setKind((model.getKind() == null ? MediaKind.FILE : model.getKind()).name());
        row.setOrdinal(ordinal);
        row.setFileName(model.getFileName());
        row.setMimeType(model.getMimeType());
        row.setSizeBytes(model.getSizeBytes());
        row.setWidthPx(model.getWidthPx());
        row.setHeightPx(model.getHeightPx());
        row.setStorageKey(model.getStorageKey());
        row.setActive(true);
        row.setCreatedAt(now);
        return row;
    }

    /** Entity-free media view mapping used by the read paths. */
    public static MediaView toMediaView(NewsMediaEntity entity) {
        MediaView view = new MediaView();
        view.setUuid(entity.getUuid());
        view.setKind(MediaKind.valueOf(entity.getKind()));
        view.setOrdinal(entity.getOrdinal());
        view.setFileName(entity.getFileName());
        view.setMimeType(entity.getMimeType());
        view.setSizeBytes(entity.getSizeBytes());
        view.setWidthPx(entity.getWidthPx());
        view.setHeightPx(entity.getHeightPx());
        return view;
    }

    /** Groups active media rows by post id, preserving ordinal order. */
    public static java.util.Map<Long, List<MediaView>> groupByPost(List<NewsMediaEntity> rows) {
        java.util.Map<Long, List<MediaView>> byPost = new java.util.HashMap<>();
        for (NewsMediaEntity row : rows) {
            byPost.computeIfAbsent(row.getPostId(), id -> new ArrayList<>())
                    .add(toMediaView(row));
        }
        return byPost;
    }

    private static String blankIfEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private static String blankIfNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
