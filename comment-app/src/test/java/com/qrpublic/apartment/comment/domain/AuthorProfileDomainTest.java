package com.qrpublic.apartment.comment.domain;

import com.qrpublic.apartment.comment.core.service.CoreAuthorService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import com.qrpublic.apartment.comment.entity.CommentAuthorAvatarEntity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The author snapshot ladder on the name side; both remote lookups point at a
 * dead port here, which is exactly the failure the design must absorb: a
 * profile service outage must never block a comment.
 */
class AuthorProfileDomainTest {

    private CoreAuthorService coreAuthor;
    private AuthorProfileDomain domain;

    @BeforeEach
    void setUp() {
        coreAuthor = Mockito.mock(CoreAuthorService.class);
        // Port 1: connect-refused immediately, both clients time out into
        // their fallbacks.
        domain = new AuthorProfileDomain("http://127.0.0.1:1", "http://127.0.0.1:1");
        ReflectionTestUtils.setField(domain, "coreAuthorService", coreAuthor);
        ReflectionTestUtils.setField(domain, "cacheMinutes", 60L);
    }

    @Test
    void unresolvedProfileFallsBackToTheUsername() {
        when(coreAuthor.findAuthor(any())).thenReturn(Optional.empty());

        AuthorSnapshot snapshot = domain.resolveSnapshot("buyer9");

        assertEquals("buyer9", snapshot.displayName());
        assertNull(snapshot.dataUrl());
        ArgumentCaptor<com.qrpublic.apartment.comment.entity.CommentAuthorAvatarEntity> cached = ArgumentCaptor
                .forClass(com.qrpublic.apartment.comment.entity.CommentAuthorAvatarEntity.class);
        verify(coreAuthor).saveAuthor(cached.capture());
        assertEquals("buyer9", cached.getValue().getFullName());
    }

    @Test
    void cachedNameIsReusedWithoutAnyRemoteCall() {
        com.qrpublic.apartment.comment.entity.CommentAuthorAvatarEntity row = new com.qrpublic.apartment.comment.entity.CommentAuthorAvatarEntity();
        row.setUsername("seller1");
        row.setFullName("Tran Van B");
        row.setDataUrl("data:image/png;base64,AA");
        row.setFetchedAt(new java.sql.Timestamp(System.currentTimeMillis()));
        when(coreAuthor.findAuthor("seller1")).thenReturn(Optional.of(row));

        AuthorSnapshot snapshot = domain.resolveSnapshot("seller1");

        assertEquals("Tran Van B", snapshot.displayName());
        assertEquals("data:image/png;base64,AA", snapshot.dataUrl());
    }

    @Test
    void readsPlainBusinessProfileWithThePubliclinkPrefix() {
        List<ClientRequest> requests = new CopyOnWriteArrayList<>();
        stubClient("publiclinkClient", HttpStatus.OK,
                "{\"name\":\" Nguyễn Văn An \",\"username\":\"buyer1\",\"role\":\"BUYER\"}", requests);
        stubClient("userClient", HttpStatus.OK, "{\"name\":\"Other name\"}", requests);

        assertEquals("Nguyễn Văn An", domain.resolveDisplayName("buyer1"));
        assertEquals(1, requests.size(), "a resolved name does not trigger the fallback call");
        assertEquals("/publiclink/api/v1/account/self", requests.get(0).url().getPath());
        assertEquals("buyer1", requests.get(0).headers().getFirst("X-User-ID"));
    }

    @Test
    void readsPlainUserDtoWhenAdminHasNoBusinessProfile() {
        List<ClientRequest> requests = new CopyOnWriteArrayList<>();
        stubClient("publiclinkClient", HttpStatus.NOT_FOUND, "", requests);
        stubClient("userClient", HttpStatus.OK, "{\"userName\":\"admin1\",\"name\":\"Trần Bình\"}", requests);

        assertEquals("Trần Bình", domain.resolveDisplayName("admin1"));
        assertEquals("/api/v1/user/findByUsername", requests.get(1).url().getPath());
    }

    @Test
    void doesNotKeepAnOldUsernameFallbackAsAPermanentCachedFullName() {
        CommentAuthorAvatarEntity row = new CommentAuthorAvatarEntity();
        row.setUsername("buyer1");
        row.setFullName("buyer1");
        row.setDataUrl("data:image/png;base64,AA");
        row.setFetchedAt(new java.sql.Timestamp(System.currentTimeMillis()));
        when(coreAuthor.findAuthor("buyer1")).thenReturn(Optional.of(row));
        stubClient("publiclinkClient", HttpStatus.OK, "{\"name\":\"Nguyễn Văn An\"}", new CopyOnWriteArrayList<>());

        assertEquals("Nguyễn Văn An", domain.resolveSnapshot("buyer1").displayName());
        assertEquals("Nguyễn Văn An", row.getFullName());
    }

    @Test
    void usernamePlaceholderFallsBackAndBatchReadsAreDeduplicatedAndCached() {
        List<ClientRequest> requests = new CopyOnWriteArrayList<>();
        stubClient("publiclinkClient", HttpStatus.OK, "{\"name\":\"buyer1\"}", requests);
        stubClient("userClient", HttpStatus.OK, "{\"name\":\"Trần Bình\"}", requests);

        assertEquals(Map.of("buyer1", "Trần Bình"), domain.resolveDisplayNames(List.of("buyer1", "buyer1")));
        assertEquals("Trần Bình", domain.resolveDisplayName("buyer1"));
        assertEquals(2, requests.size());
    }

    private void stubClient(String field, HttpStatus status, String body, List<ClientRequest> requests) {
        WebClient client = WebClient.builder().baseUrl("http://profile.test")
                .exchangeFunction(request -> {
                    requests.add(request);
                    return Mono.just(ClientResponse.create(status).header("Content-Type", "application/json")
                            .body(body).build());
                }).build();
        ReflectionTestUtils.setField(domain, field, client);
    }

    @Test
    void publicAvatarReadsOnlyTheCache() {
        com.qrpublic.apartment.comment.entity.CommentAuthorAvatarEntity row = new com.qrpublic.apartment.comment.entity.CommentAuthorAvatarEntity();
        row.setDataUrl("data:image/png;base64,BB");
        when(coreAuthor.findAuthor("seller1")).thenReturn(Optional.of(row));
        when(coreAuthor.findAuthor("nobody")).thenReturn(Optional.empty());

        assertEquals("data:image/png;base64,BB", domain.cachedAvatar("seller1"));
        assertNull(domain.cachedAvatar("nobody"));
    }
}
