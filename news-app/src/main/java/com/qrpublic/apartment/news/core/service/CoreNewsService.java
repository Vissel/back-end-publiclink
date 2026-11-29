package com.qrpublic.apartment.news.core.service;

import com.qrpublic.apartment.news.entity.NewsImageEntity;
import com.qrpublic.apartment.news.entity.NewsPostEntity;
import com.qrpublic.apartment.news.entity.NewsVoteEntity;
import com.qrpublic.apartment.news.repository.NewsImageRepository;
import com.qrpublic.apartment.news.repository.NewsPostRepository;
import com.qrpublic.apartment.news.repository.NewsVoteRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;

/**
 * Transactional data access of news rows. Like comment-app's CoreCommentService
 * it returns detached entities (all needed columns are simple fields; images
 * are fetched per page in one query, so no lazy association is ever traversed).
 */
@Service
public class CoreNewsService {

    @Autowired
    private NewsPostRepository postRepository;

    @Autowired
    private NewsVoteRepository voteRepository;

    @Autowired
    private NewsImageRepository imageRepository;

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

    /** One feed page; cursor parts are null for the first page. */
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

    @Transactional(readOnly = true)
    public List<NewsPostEntity> findGuidelines(int limit) {
        return postRepository.findGuidelines(PageRequest.of(0, limit));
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

    @Transactional(readOnly = true)
    public List<NewsImageEntity> findImages(List<Long> postIds) {
        return postIds.isEmpty() ? List.of()
                : imageRepository.findByPostIdInOrderByPostIdAscOrdinalAsc(postIds);
    }

    @Transactional(readOnly = true)
    public Optional<NewsImageEntity> findImageByUuid(String uuid) {
        if (uuid == null || uuid.isBlank()) {
            return Optional.empty();
        }
        return imageRepository.findByUuid(uuid);
    }

    @Transactional
    public NewsImageEntity saveImage(NewsImageEntity entity) {
        return imageRepository.save(entity);
    }
}
