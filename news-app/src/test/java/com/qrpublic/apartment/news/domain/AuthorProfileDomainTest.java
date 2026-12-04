package com.qrpublic.apartment.news.domain;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AuthorProfileDomainTest {
    private AuthorProfileDomain domain;
    private final List<ClientRequest> calls = new CopyOnWriteArrayList<>();
    private String businessJson = "{\"name\":\" Nguyễn Văn An \",\"username\":\"writer1\",\"role\":\"SELLER\"}";
    private String userJson = "{\"name\":\"Trần Bình\",\"userName\":\"writer1\"}";
    private HttpStatus businessStatus = HttpStatus.OK;
    private HttpStatus userStatus = HttpStatus.OK;

    @BeforeEach
    void setUp() {
        domain = new AuthorProfileDomain("http://business.test", "http://user.test");
        ReflectionTestUtils.setField(domain, "publiclinkClient", client(true));
        ReflectionTestUtils.setField(domain, "userClient", client(false));
    }

    @Test
    void readsThePlainBusinessDtoAtTheServiceBasePathAndSkipsFallback() {
        assertEquals("Nguyễn Văn An", domain.resolveDisplayName("writer1"));
        assertEquals(1, calls.size());
        assertEquals("/publiclink/api/v1/account/self", calls.get(0).url().getPath());
        assertEquals("writer1", calls.get(0).headers().getFirst("X-User-ID"));
    }

    @Test
    void anAdminWithoutABusinessRowUsesThePlainUserDto() {
        businessStatus = HttpStatus.NOT_FOUND;
        assertEquals("Trần Bình", domain.resolveDisplayName("admin1"));
        assertEquals("/api/v1/user/findByUsername", calls.get(1).url().getPath());
        assertEquals("POST", calls.get(1).method().name());
    }

    @Test
    void aUsernamePlaceholderIsNotTreatedAsAFullName() {
        businessJson = "{\"name\":\"writer1\"}";
        assertEquals("Trần Bình", domain.resolveDisplayName("writer1"));
    }

    @Test
    void whitespaceAndUnavailableProfilesHaveSafeFallbacks() {
        businessJson = "{\"name\":\"   \"}";
        userStatus = HttpStatus.SERVICE_UNAVAILABLE;
        assertEquals("writer1", domain.resolveDisplayName("writer1"));
        assertEquals("writer1", domain.resolveDisplayName("writer1"));
        assertEquals(2, calls.size(), "negative cache prevents retries for every row");
    }

    @Test
    void resolvesDistinctAuthorsOnceAndCachesBetweenReads() {
        assertEquals(Map.of("writer1", "Nguyễn Văn An"),
                domain.resolveDisplayNames(List.of("writer1", "writer1")));
        assertEquals("Nguyễn Văn An", domain.resolveDisplayName("writer1"));
        assertEquals(1, calls.size());
    }

    private WebClient client(boolean business) {
        return WebClient.builder().baseUrl(business ? "http://business.test" : "http://user.test")
                .exchangeFunction(request -> {
                    calls.add(request);
                    return Mono.just(ClientResponse.create(business ? businessStatus : userStatus)
                            .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                            .body(business ? businessJson : userJson).build());
                }).build();
    }
}
