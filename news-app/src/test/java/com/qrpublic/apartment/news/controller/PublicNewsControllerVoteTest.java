package com.qrpublic.apartment.news.controller;

import com.qrpublic.apartment.news.response.FeedResponse;
import com.qrpublic.apartment.news.response.VoteResultDTO;
import com.qrpublic.apartment.news.service.NewsService;
import com.qrpublic.apartment.news.template.model.Result;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.WebFluxTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The HTTP layer of "liking needs no account": the vote must be reachable on
 * the
 * gateway's permit-all namespace, and the two identity headers must arrive as
 * one
 * resolved voter key. A mapping typo here would 404 through the gateway and
 * look
 * like a routing problem, so it is pinned at the boundary instead of the
 * domain.
 */
@WebFluxTest(PublicNewsController.class)
class PublicNewsControllerVoteTest {

    @Autowired
    private WebTestClient client;

    @MockBean
    private NewsService newsService;

    private static final String UUID = "6f1c9a2e-3b44-4c1a-9d7e-0a5b2c8e1f44";

    @Test
    void anAnonymousVoteReachesTheServiceKeyedByItsBrowser() {
        when(newsService.vote(any(), any(), any())).thenReturn(Result.success(new VoteResultDTO()));

        client.post().uri("/api/v1/public/posts/{uuid}/vote", "post-1")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"vote\":1}")
                .header("X-Device-Id", UUID)
                .exchange()
                .expectStatus().isOk();

        verify(newsService).vote(eq("post-1"), eq(1), eq("dev:" + UUID));
    }

    @Test
    void aSignedInVoteIsKeyedByTheAccountEvenWhenTheBrowserSendsAToken() {
        when(newsService.vote(any(), any(), any())).thenReturn(Result.success(new VoteResultDTO()));

        client.post().uri("/api/v1/public/posts/{uuid}/vote", "post-1")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"vote\":-1}")
                .header("X-User-ID", "writerA")
                .header("X-Device-Id", UUID)
                .exchange()
                .expectStatus().isOk();

        verify(newsService).vote(eq("post-1"), eq(-1), eq("writerA"));
    }

    @Test
    void aForgedLookingDeviceTokenNeverBecomesAUsername() {
        when(newsService.vote(any(), any(), any())).thenReturn(Result.success(new VoteResultDTO()));

        client.post().uri("/api/v1/public/posts/{uuid}/vote", "post-1")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"vote\":1}")
                .header("X-Device-Id", "writerA")
                .exchange()
                .expectStatus().isOk();

        // The token is not a UUID, so it collapses to no identity rather than
        // letting a client vote as writerA by naming it in a header.
        verify(newsService).vote(eq("post-1"), eq(1), isNull());
    }

    @Test
    void readsCarryTheSameKeySoMyVoteSurvivesAReload() {
        when(newsService.feed(any(), any(), any(), any(), anyBoolean(), anyBoolean()))
                .thenReturn(Result.success(new FeedResponse()));

        client.get().uri("/api/v1/public/posts")
                .header("X-Device-Id", UUID)
                .exchange()
                .expectStatus().isOk();

        verify(newsService).feed(any(), any(), any(), eq("dev:" + UUID), eq(false), eq(false));
        verify(newsService, never()).vote(any(), any(), any());
    }
}
