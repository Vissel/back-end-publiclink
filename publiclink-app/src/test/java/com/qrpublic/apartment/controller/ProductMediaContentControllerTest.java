package com.qrpublic.apartment.controller;

import com.qrpublic.apartment.entity.ProductMediaAsset;
import com.qrpublic.apartment.product.ProductMediaAssetDomain;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.WebFluxTest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.mockito.Mockito.when;

/**
 * The HTTP contract a browser depends on, pinned at the boundary rather than in
 * the domain: a {@code <video>} element opens with a {@code Range} probe, and
 * an
 * answer that ignores it - or a 206 without Content-Range - is what makes
 * mobile
 * Safari refuse to play. The bytes are a {@code Resource}, so the framework
 * does
 * the slicing and zero-copies the file; what is checked here is that the
 * controller's own headers and guards leave that path intact.
 */
@WebFluxTest(ProductMediaContentController.class)
class ProductMediaContentControllerTest {

    private static final String ASSET = "6f1c9a2e-3b44-4c1a-9d7e-0a5b2c8e1f44";
    private static final String SHA = "abc123";
    private static final byte[] BODY = sequentialBytes();

    @Autowired
    private WebTestClient client;

    @MockitoBean
    private ProductMediaAssetDomain assetDomain;

    private Path file;

    @BeforeEach
    void serveOneKnownFile() throws IOException {
        file = Files.createTempFile("pl-media-content", ".png");
        Files.write(file, BODY);
        ProductMediaAsset asset = new ProductMediaAsset();
        asset.setUuid(ASSET);
        asset.setStorageKey(file.getFileName().toString());
        asset.setMediaType("IMAGE");
        asset.setMimeType("image/png");
        asset.setSizeBytes(BODY.length);
        asset.setSha256(SHA);
        asset.setState(ProductMediaAsset.STATE_BOUND);
        when(assetDomain.resolveForDownload(ASSET)).thenReturn(new ProductMediaAssetDomain.Download(asset, file));
    }

    @Test
    void aFullReadStreamsTheFileWithCachingHeaders() {
        client.get().uri(uri(ASSET))
                .exchange()
                .expectStatus().isOk()
                .expectHeader().contentType("image/png")
                .expectHeader().valueEquals(HttpHeaders.ACCEPT_RANGES, "bytes")
                .expectHeader().valueEquals(HttpHeaders.CACHE_CONTROL,
                        "public, max-age=31536000, immutable")
                .expectHeader().valueEquals(HttpHeaders.CONTENT_LENGTH, String.valueOf(BODY.length))
                .expectHeader().exists(HttpHeaders.ETAG)
                .expectBody(byte[].class).isEqualTo(BODY);
    }

    @Test
    void anUnchangedConditionalRequestAnswersWithoutTheBody() {
        client.get().uri(uri(ASSET))
                .header(HttpHeaders.IF_NONE_MATCH, "\"" + SHA + "\"")
                .exchange()
                .expectStatus().isNotModified()
                .expectHeader().exists(HttpHeaders.ETAG)
                .expectBody().isEmpty();
    }

    @Test
    void aRangeRequestAnswersTheSliceAPlayerSeeksFor() {
        client.get().uri(uri(ASSET))
                .header(HttpHeaders.RANGE, "bytes=4-7")
                .exchange()
                .expectStatus().isEqualTo(206)
                .expectHeader().valueEquals(HttpHeaders.CONTENT_RANGE, "bytes 4-7/" + BODY.length)
                .expectHeader().valueEquals(HttpHeaders.CONTENT_LENGTH, "4")
                .expectBody(byte[].class).isEqualTo(new byte[] { 4, 5, 6, 7 });
    }

    @Test
    void anOpenEndedRangeRunsToTheEndOfTheFile() {
        client.get().uri(uri(ASSET))
                .header(HttpHeaders.RANGE, "bytes=12-")
                .exchange()
                .expectStatus().isEqualTo(206)
                .expectHeader().valueEquals(HttpHeaders.CONTENT_RANGE, "bytes 12-15/" + BODY.length)
                .expectBody(byte[].class).isEqualTo(new byte[] { 12, 13, 14, 15 });
    }

    @Test
    void aRangePastTheEndIsUnsatisfiableRatherThanAnError() {
        client.get().uri(uri(ASSET))
                .header(HttpHeaders.RANGE, "bytes=100-")
                .exchange()
                .expectStatus().isEqualTo(416)
                .expectHeader().valueEquals(HttpHeaders.CONTENT_RANGE, "bytes */" + BODY.length);
    }

    @Test
    void anUnparseableRangeIsARangeErrorAndNeverACrash() {
        // RFC 9110 would allow ignoring the header, but the header is parsed before
        // the body is written, so a controller that wanted to ignore it would have
        // to give up the framework's zero-copy streaming. No browser sends this.
        client.get().uri(uri(ASSET))
                .header(HttpHeaders.RANGE, "bytes=nonsense")
                .exchange()
                .expectStatus().isEqualTo(416)
                .expectHeader().valueEquals(HttpHeaders.ACCEPT_RANGES, "bytes");
    }

    @Test
    void aHeadRequestAnnouncesTheFileWithoutSendingIt() {
        client.head().uri(uri(ASSET))
                .exchange()
                .expectStatus().isOk()
                .expectHeader().exists(HttpHeaders.ETAG)
                .expectBody().isEmpty();
    }

    private static String uri(String assetUuid) {
        return "/api/v1/publish/product-media/" + assetUuid;
    }

    private static byte[] sequentialBytes() {
        byte[] bytes = new byte[16];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) i;
        }
        return bytes;
    }
}
