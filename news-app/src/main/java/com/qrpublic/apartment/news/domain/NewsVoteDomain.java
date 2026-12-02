package com.qrpublic.apartment.news.domain;

import com.qrpublic.apartment.news.core.model.PostType;
import com.qrpublic.apartment.news.core.service.CoreNewsService;
import com.qrpublic.apartment.news.entity.NewsPostEntity;
import com.qrpublic.apartment.news.entity.NewsVoteEntity;
import com.qrpublic.apartment.news.exception.ApplicationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.util.Optional;

/**
 * The Reddit-style reaction: one row per (post, viewer) holding +1 or -1,
 * toggled by {@link VotePlan}, with the post's denormalised tallies moved by
 * the plan's deltas in the same transaction.
 *
 * Guidelines carry no vote bar (rules are not ranked), so voting on one is
 * refused here, not just hidden in the UI.
 *
 * <p>
 * {@code voterKey} is resolved by the controller and is never taken from the
 * body
 * or from a raw header: a signed-in viewer's gateway-forwarded username, or an
 * anonymous viewer's {@code dev:<uuid>} device token. The column is named
 * {@code username} but holds either, and the {@code dev:} prefix keeps the two
 * namespaces from colliding. A blank key means the request carried neither, and
 * is refused — an unkeyed vote could be repeated without limit.
 */
@Slf4j
@Component
public class NewsVoteDomain {

    /** Outcome of one vote click: the fresh tallies plus the viewer's state. */
    public record VoteOutcome(int upCount, int downCount, int score, Integer myVote) {
    }

    @Autowired
    private CoreNewsService coreNewsService;

    public VoteOutcome vote(String uuid, Integer requested, String voterKey) {
        if (voterKey == null || voterKey.isBlank()) {
            throw new ApplicationException("Sign in, or allow this browser to remember your vote.", 401);
        }
        if (requested == null || (requested != 1 && requested != -1 && requested != 0)) {
            throw new IllegalArgumentException("A vote must be 1, -1 or 0.");
        }
        NewsPostEntity post = coreNewsService.findPostByUuid(uuid)
                .orElseThrow(() -> new ApplicationException("Post not found.", 404));
        if (post.isDeleted()) {
            throw new ApplicationException("This post was deleted.", 404);
        }
        if (!PostType.NEWS.name().equals(post.getPostType())) {
            throw new ApplicationException("Guidelines cannot be voted on.", 400);
        }

        Optional<NewsVoteEntity> existing = coreNewsService.findVote(post.getId(), voterKey);
        VotePlan plan = VotePlan.plan(existing.map(NewsVoteEntity::getVote).orElse(null), requested);

        if (plan.newVote() == 0) {
            existing.ifPresent(coreNewsService::deleteVote);
        } else {
            NewsVoteEntity row = existing.orElseGet(() -> {
                NewsVoteEntity created = new NewsVoteEntity();
                created.setPostId(post.getId());
                created.setUsername(voterKey);
                created.setCreatedAt(new Timestamp(System.currentTimeMillis()));
                return created;
            });
            row.setVote(plan.newVote());
            coreNewsService.saveVote(row);
        }

        NewsPostEntity updated = post;
        if (plan.deltaUp() != 0 || plan.deltaDown() != 0) {
            updated = coreNewsService.applyVoteDeltas(
                    post.getId(), plan.deltaUp(), plan.deltaDown(), plan.deltaScore());
        }
        log.info("Vote on {} by {}: {} -> {}", uuid, voterKey,
                existing.map(NewsVoteEntity::getVote).orElse(0), plan.newVote());
        return new VoteOutcome(updated.getUpCount(), updated.getDownCount(),
                updated.getScore(), plan.newVote() == 0 ? null : plan.newVote());
    }
}
