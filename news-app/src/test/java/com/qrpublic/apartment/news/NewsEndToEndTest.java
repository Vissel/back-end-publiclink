package com.qrpublic.apartment.news;

import com.qrpublic.apartment.news.core.model.PostType;
import com.qrpublic.apartment.news.core.model.PostView;
import com.qrpublic.apartment.news.domain.AuthorProfileDomain;
import com.qrpublic.apartment.news.domain.CommentCountClient;
import com.qrpublic.apartment.news.domain.FeedPage;
import com.qrpublic.apartment.news.domain.ImageUploadPayload;
import com.qrpublic.apartment.news.domain.NewsPostDomain;
import com.qrpublic.apartment.news.domain.NewsVoteDomain;
import com.qrpublic.apartment.news.exception.ApplicationException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * End-to-end wiring through the REAL stack: Liquibase runs the production
 * changelog against H2 in MySQL mode, Hibernate validates every entity
 * mapping against the created tables, and the feed sorts, the pinned
 * guideline band and the vote toggle/flip deltas execute through actual SQL.
 * Only the external services are mocked (no comment/publiclink/user host
 * exists in the test environment).
 */
@SpringBootTest
@ActiveProfiles("boottest")
@Transactional
class NewsEndToEndTest {

        @Autowired
        NewsPostDomain postDomain;

        @Autowired
        NewsVoteDomain voteDomain;

        @MockBean
        AuthorProfileDomain authorProfileDomain;

        @MockBean
        CommentCountClient commentCountClient;

        @Test
        void feedSortsNewFirstWithGuidelinesPinnedOnTop() throws IOException {
                stubExternal();

                PostView older = postDomain.create(PostType.NEWS, "older story", "body one", List.of(), "writerA");
                PostView newer = postDomain.create(PostType.NEWS, "newer story", null,
                                List.of(upload(30, 10)), "writerB");
                postDomain.create(PostType.GUIDELINE, "house rules", "be nice", List.of(), "admin1");

                FeedPage page = postDomain.feed(false, null, 10, null);
                assertEquals(List.of("newer story", "older story"), titles(page.posts()),
                                "the new sort is newest first and never mixes guidelines in");
                assertEquals(List.of("house rules"), titles(page.guidelines()),
                                "the pinned band rides on the first page only");
                assertEquals(30, page.posts().get(0).getImages().get(0).getWidthPx(),
                                "the stored natural width drives the collage layout");

                // Votes move the TOP sort, which reads the denormalised score column.
                voteDomain.vote(newer.getUuid(), 1, "voterX");
                voteDomain.vote(older.getUuid(), 1, "voterY");
                voteDomain.vote(older.getUuid(), 1, "voterZ");
                FeedPage top = postDomain.feed(true, null, 10, null);
                assertEquals(List.of("older story", "newer story"), titles(top.posts()));
                assertEquals(2, top.posts().get(0).getScore());
                assertNull(top.posts().get(0).getMyVote(), "anonymous reads carry no vote");
                assertEquals(List.of("older story"), titles(
                                postDomain.feed(true, null, 1, "voterX").posts()), "one-page keyset");
                // voterX upvoted "newer story" only; the identity decorates that row.
                assertEquals(1, postDomain.feed(true, null, 10, "voterX").posts().get(1).getMyVote(),
                                "a forwarded identity decorates the page with its own votes");
        }

        @Test
        void voteToggleFlipAndClearMoveTheTalliesExactly() {
                stubExternal();
                PostView post = postDomain.create(PostType.NEWS, "vote me", null, List.of(), "writerA");

                NewsVoteDomain.VoteOutcome up = voteDomain.vote(post.getUuid(), 1, "voterX");
                assertEquals(1, up.upCount());
                assertEquals(1, up.score());
                assertEquals(1, up.myVote());

                NewsVoteDomain.VoteOutcome cleared = voteDomain.vote(post.getUuid(), 1, "voterX");
                assertEquals(0, cleared.upCount(), "the same value again toggles off");
                assertNull(cleared.myVote());

                voteDomain.vote(post.getUuid(), -1, "voterX");
                NewsVoteDomain.VoteOutcome flipped = voteDomain.vote(post.getUuid(), 1, "voterX");
                assertEquals(1, flipped.upCount(), "a flip leaves nothing in the down tally");
                assertEquals(0, flipped.downCount());
                assertEquals(1, flipped.score());

                PostView detail = postDomain.detail(post.getUuid(), "voterX");
                assertEquals(1, detail.getScore());
                assertEquals(1, detail.getMyVote());

                ApplicationException onGuideline = assertThrows(ApplicationException.class,
                                () -> voteDomain.vote(postDomain.create(PostType.GUIDELINE, "rules", null,
                                                List.of(), "admin1").getUuid(), 1, "voterX"));
                assertEquals(400, onGuideline.getErrorCode(), "rules are not ranked");
        }

        @Test
        void authorOnlyRulesShareCountingAndSoftDeleteHoldOnRealRows() {
                stubExternal();
                PostView post = postDomain.create(PostType.NEWS, "mine", "original", List.of(), "writerA");

                assertEquals(403, assertThrows(ApplicationException.class,
                                () -> postDomain.edit(post.getUuid(), "hijack", "x", "intruder")).getErrorCode());
                assertEquals(401, assertThrows(ApplicationException.class,
                                () -> postDomain.delete(post.getUuid(), " ")).getErrorCode());

                PostView edited = postDomain.edit(post.getUuid(), "mine, improved", "rewritten", "writerA");
                assertEquals("mine, improved", edited.getTitle());
                assertTrue(edited.getEditedAt() != null);

                assertEquals(1, postDomain.share(post.getUuid()));
                assertEquals(2, postDomain.share(post.getUuid()));

                postDomain.delete(post.getUuid(), "writerA");
                assertFalse(titles(postDomain.feed(false, null, 10, null).posts()).contains("mine, improved"),
                                "a deleted post leaves the feed");
                assertTrue(postDomain.detail(post.getUuid(), null).isDeleted(),
                                "the link still resolves, rendered as a placeholder");
                assertEquals(404, assertThrows(ApplicationException.class,
                                () -> postDomain.share(post.getUuid())).getErrorCode());
        }

        /**
         * Liking needs no account, so an anonymous visitor arrives as a browser
         * token. This runs the real unique key: the toggle must hold per device,
         * two devices must not share one row, and a token must never land on an
         * account's row.
         */
        @Test
        void anonymousVisitorsVoteAsTheirBrowserAndStaySeparate() {
                stubExternal();
                PostView post = postDomain.create(PostType.NEWS, "public square", null, List.of(), "writerA");
                String browserOne = "dev:6f1c9a2e-3b44-4c1a-9d7e-0a5b2c8e1f44";
                String browserTwo = "dev:11111111-2222-4333-8444-555555555555";

                NewsVoteDomain.VoteOutcome up = voteDomain.vote(post.getUuid(), 1, browserOne);
                assertEquals(1, up.score());
                assertEquals(1, up.myVote(), "the toggle state comes back for a visitor too");

                // Same browser, second tap: toggles off rather than double-counting.
                assertEquals(0, voteDomain.vote(post.getUuid(), 1, browserOne).score());

                voteDomain.vote(post.getUuid(), 1, browserOne);
                voteDomain.vote(post.getUuid(), 1, browserTwo);
                assertEquals(3, voteDomain.vote(post.getUuid(), 1, "writerB").score(),
                                "a signed-in vote joins two device votes as a third distinct row");

                // Reads decorate with the same key the vote was written under.
                assertEquals(1, postDomain.detail(post.getUuid(), browserOne).getMyVote());
                assertEquals(1, postDomain.detail(post.getUuid(), "writerB").getMyVote());
                assertNull(postDomain.detail(post.getUuid(), browserTwo.replace("11111111", "99999999"))
                                .getMyVote(), "an unknown browser sees no vote of its own");

                assertEquals(401, assertThrows(ApplicationException.class,
                                () -> voteDomain.vote(post.getUuid(), 1, null)).getErrorCode(),
                                "no key at all stays refused, or every refresh is a new vote");
        }

        @Test
        void existingFeedGuidelineAndDetailShowFullNamesButOwnershipStaysOnUsername() {
                stubExternal();
                when(authorProfileDomain.resolveDisplayName(anyString()))
                                .thenAnswer(invocation -> invocation.getArgument(0));
                PostView post = postDomain.create(PostType.NEWS, "legacy post", null, List.of(), "writerA");
                postDomain.create(PostType.GUIDELINE, "legacy rules", null, List.of(), "admin1");
                assertEquals("writerA", post.getAuthorDisplayName());
                when(authorProfileDomain.resolveDisplayNames(any())).thenReturn(Map.of(
                                "writerA", "Nguyễn Văn An", "admin1", "Trần Bình"));

                FeedPage feed = postDomain.feed(false, null, 10, null);
                assertEquals("Nguyễn Văn An", feed.posts().get(0).getAuthorDisplayName());
                assertEquals("Trần Bình", feed.guidelines().get(0).getAuthorDisplayName());
                PostView detail = postDomain.detail(post.getUuid(), null);
                assertEquals("Nguyễn Văn An", detail.getAuthorDisplayName());
                assertEquals("writerA", detail.getAuthorUsername());
                assertEquals(403, assertThrows(ApplicationException.class,
                                () -> postDomain.edit(post.getUuid(), "hijack", null, "Nguyễn Văn An")).getErrorCode());
                assertEquals("Nguyễn Văn An", postDomain.edit(post.getUuid(), "own edit", null, "writerA")
                                .getAuthorDisplayName());
        }

        @Test
        void profileOutageKeepsAnExistingFullNameSnapshot() {
                stubExternal();
                PostView post = postDomain.create(PostType.NEWS, "known name", null, List.of(), "writerA");
                when(authorProfileDomain.resolveDisplayNames(any())).thenReturn(Map.of("writerA", "writerA"));
                assertEquals("Name writerA", postDomain.detail(post.getUuid(), null).getAuthorDisplayName());
        }

        // ------------------------------------------------------------------ helpers

        private void stubExternal() {
                when(authorProfileDomain.resolveDisplayName(anyString()))
                                .thenAnswer(invocation -> "Name " + invocation.getArgument(0));
                when(commentCountClient.counts(any())).thenReturn(Map.of());
        }

        private static ImageUploadPayload upload(int width, int height) throws IOException {
                BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                ImageIO.write(image, "png", out);
                return new ImageUploadPayload(out.toByteArray(), "shot.png", "image/png");
        }

        private static List<String> titles(List<PostView> views) {
                return views.stream().map(PostView::getTitle).toList();
        }
}
