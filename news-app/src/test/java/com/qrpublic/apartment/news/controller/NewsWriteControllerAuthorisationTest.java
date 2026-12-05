package com.qrpublic.apartment.news.controller;

import com.qrpublic.apartment.news.core.model.PostType;
import com.qrpublic.apartment.news.request.CreatePostRequest;
import com.qrpublic.apartment.news.response.PostDTO;
import com.qrpublic.apartment.news.service.NewsService;
import com.qrpublic.apartment.news.template.model.Result;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.WebFluxTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Whether this service publishes for a given caller.
 *
 * <p>
 * The gateway normally decides this, so a test of the role string alone would
 * prove
 * nothing about the request path. This drives the real route and asserts the
 * part
 * that matters beyond the status code: a refusal must not have reached the
 * service,
 * because a gate that returns 403 after running the create would have published
 * the
 * post anyway.
 *
 * <p>
 * The author is still taken from {@code X-User-ID}, so the allowed cases send
 * both
 * headers exactly as the gateway would.
 */
@WebFluxTest(NewsWriteController.class)
class NewsWriteControllerAuthorisationTest {

    private static final String AUTHOR = "user01";

    @MockBean
    private NewsService newsService;

    @Autowired
    private WebTestClient client;

    @BeforeEach
    void publishSucceedsWhenItIsAllowed() {
        reset(newsService);
        PostDTO created = new PostDTO();
        created.setUuid("post-1");
        created.setTitle("Announcement");
        when(newsService.create(any(PostType.class), any(CreatePostRequest.class), anyList(), any()))
                .thenReturn(Result.success(created));
    }

    private WebTestClient.ResponseSpec post(String rolesHeader) {
        MultiValueMap<String, String> parts = new LinkedMultiValueMap<>();
        parts.add("title", "Announcement");

        return client.post()
                .uri("/api/v1/posts")
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .header("X-User-ID", AUTHOR)
                .header(NewsAuthorisation.ROLES_HEADER, rolesHeader)
                .bodyValue(parts)
                .exchange();
    }

    @Test
    void aWriterIsAllowedToPublish() {
        post("SELLER,WRITER").expectStatus().isOk();

        verify(newsService).create(eq(PostType.NEWS), any(CreatePostRequest.class), anyList(), eq(AUTHOR));
    }

    @Test
    void anAdminIsAllowedWithoutHoldingWriter() {
        post("Admin").expectStatus().isOk();

        verify(newsService).create(any(PostType.class), any(CreatePostRequest.class), anyList(), eq(AUTHOR));
    }

    /**
     * The point of the new role: holding SELLER is no longer enough to post, so a
     * seller who was never granted writer is refused rather than silently accepted.
     */
    @Test
    void aSellerWithoutWriterIsRefusedAndThePostIsNeverWritten() {
        post("SELLER").expectStatus().isForbidden();

        verify(newsService, never()).create(any(), any(), any(), any());
    }

    @Test
    void aBuyerIsRefused() {
        post("BUYER").expectStatus().isForbidden();

        verify(newsService, never()).create(any(), any(), any(), any());
    }

    /**
     * A missing header means the request did not pass a gateway that checked. The
     * second layer defaults to refusal, so a direct call to this port cannot
     * publish.
     */
    @Test
    void anAbsentRolesHeaderIsRefusedRatherThanAssumedAllowed() {
        MultiValueMap<String, String> parts = new LinkedMultiValueMap<>();
        parts.add("title", "Announcement");

        client.post()
                .uri("/api/v1/posts")
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .header("X-User-ID", AUTHOR)
                .bodyValue(parts)
                .exchange()
                .expectStatus().isForbidden();

        verify(newsService, never()).create(any(), any(), any(), any());
    }

    @Test
    void blankAndUnrelatedRoleValuesDoNotSneakThrough() {
        post(" ").expectStatus().isForbidden();
        post("SELLER, BUYER").expectStatus().isForbidden();
        post("WRITERISH").expectStatus().isForbidden();

        verify(newsService, never()).create(any(), any(), any(), any());
    }

    /**
     * Casing and spacing vary between what the gateway stores and what an operator
     * types, and the gateway's own matchers are case-sensitive. This layer must not
     * be
     * stricter than the one above it, or a valid writer gets a 403 here after
     * passing
     * the gateway.
     */
    @Test
    void roleMatchingIgnoresCaseAndSurroundingSpace() {
        post(" seller , writer ").expectStatus().isOk();
        post("BADMINTON_ADMIN").expectStatus().isOk();
    }

    /**
     * A refusal must be explainable. The previous behaviour was a bare 403 with
     * an empty body, which left the browser unable to say WHY the button did
     * nothing; the reason now travels as a stable code the UI localises.
     */
    @Test
    void aRefusalCarriesAStableCodeTheBrowserCanExplain() {
        post("SELLER")
                .expectStatus().isForbidden()
                .expectBody()
                .jsonPath("$.code").isEqualTo("NOT_AUTHORISED");
    }
}
