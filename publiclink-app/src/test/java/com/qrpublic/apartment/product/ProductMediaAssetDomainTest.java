package com.qrpublic.apartment.product;

import com.qrpublic.apartment.entity.Picture;
import com.qrpublic.apartment.entity.ProductMediaAsset;
import com.qrpublic.apartment.entity.Request;
import com.qrpublic.apartment.exception.ApplicationException;
import com.qrpublic.apartment.repository.ProductMediaAssetRepository;
import com.qrpublic.apartment.repository.RequestRepository;
import com.qrpublic.apartment.requestmodel.PictureDTO;
import com.qrpublic.apartment.service.CallerRoleService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * The two halves of disk media kept together: a file that exists on the host
 * and
 * the metadata row that makes it reachable. What is pinned here is the security
 * boundary of the whole design - an uploaded file belongs to exactly one sale
 * environment, is only readable once a product adopted it, and can never be
 * mounted onto somebody else's product by guessing a uuid.
 */
@ActiveProfiles("test")
@DataJpaTest(properties = {
        "spring.liquibase.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:product-media;DB_CLOSE_DELAY=-1;MODE=MySQL",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:schema-test.sql",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.hbm2ddl.create_namespaces=true",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.jpa.properties.hibernate.globally_quoted_identifiers=true"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({ ProductMediaAssetDomain.class, ProductMediaStore.class, ProductMediaPolicy.class })
class ProductMediaAssetDomainTest {

    private static final byte[] PNG_BYTES = pngBytes();
    private static final String INLINE_IMAGE = "data:image/png;base64,aW1hZ2U=";
    private static final String INLINE_VIDEO = "data:video/mp4;base64,dmlkZW8=";
    private Path mediaDir;

    @Autowired
    private ProductMediaAssetDomain assetDomain;

    @Autowired
    private ProductMediaStore store;

    @Autowired
    private ProductMediaPolicy policy;

    @Autowired
    private ProductMediaAssetRepository assetRepository;

    @Autowired
    private RequestRepository requestRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @MockitoBean
    private CallerRoleService callerRoleService;

    private Request request;

    @BeforeEach
    void storeIntoAProjectFreeDirectory() throws IOException {
        mediaDir = Files.createTempDirectory("pl-product-media");
        ReflectionTestUtils.setField(policy, "configuredUploadDir", mediaDir.toString());
        ReflectionTestUtils.setField(policy, "maxImageBytes", (long) ProductMediaValidator.MAX_IMAGE_BYTES);
        ReflectionTestUtils.setField(policy, "maxVideoBytes", (long) ProductMediaValidator.MAX_VIDEO_BYTES);
        ReflectionTestUtils.setField(policy, "maxAttachments", ProductMediaValidator.MAX_ATTACHMENTS);

        request = new Request();
        request.setReqUUID(UUID.randomUUID().toString());
        request.setSellerName("seller");
        requestRepository.save(request);
        when(callerRoleService.isAdmin(anyString())).thenReturn(false);
    }

    @Test
    void anUploadBecomesAFilePlusAReadyAsset() {
        ProductMediaAsset asset = assetDomain.store(upload(PNG_BYTES, "photo.png", "image/png"),
                request.getReqUUID(), "seller");

        assertThat(asset.getState()).isEqualTo(ProductMediaAsset.STATE_READY);
        assertThat(asset.getMediaType()).isEqualTo(ProductMediaValidator.IMAGE);
        assertThat(asset.getMimeType()).isEqualTo("image/png");
        assertThat(asset.getSizeBytes()).isEqualTo(PNG_BYTES.length);
        assertThat(asset.getRequestUuid()).isEqualTo(request.getReqUUID());
        assertThat(asset.getOwnerUsername()).isEqualTo("seller");
        assertThat(store.resolveForRead(asset.getStorageKey())).exists();
        // The file is stored under a generated name, never the client's.
        assertThat(asset.getStorageKey()).doesNotContain("photo");
    }

    /**
     * The production upload 500: the ownership check used findByReqUUID, whose
     * PESSIMISTIC_READ lock Hibernate refuses outside a transaction, so every
     * upload answered an empty 500 while this test class passed (its own
     * transaction hid the problem). Suspending that transaction reproduces the
     * request thread, and the test fails again if the locked finder comes back.
     */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void anUploadWorksOnARequestThreadThatHasNoTransaction() {
        Request committed = new Request();
        committed.setReqUUID(UUID.randomUUID().toString());
        committed.setSellerName("seller");
        // The rows @BeforeEach wrote live in the now-suspended transaction, so the
        // request this test reads has to be committed on its own first.
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> requestRepository.save(committed));

        ProductMediaAsset asset = assetDomain.store(upload(PNG_BYTES, "photo.png", "image/png"),
                committed.getReqUUID(), "seller");

        assertThat(asset.getState()).isEqualTo(ProductMediaAsset.STATE_READY);
        assertThat(asset.getRequestUuid()).isEqualTo(committed.getReqUUID());
    }

    @Test
    void aRenamedExecutableNeverBecomesAnAsset() {
        byte[] binary = new byte[PNG_BYTES.length];
        binary[0] = 'M';
        binary[1] = 'Z';

        assertThatThrownBy(() -> assetDomain.store(upload(binary, "photo.png", "image/png"),
                request.getReqUUID(), "seller"))
                .isInstanceOf(ApplicationException.class)
                .hasMessageContaining("not a supported image or video");
        assertThat(assetRepository.count()).isZero();
    }

    @Test
    void onlyTheEnvironmentOwnerOrAnAdminMayUpload() {
        assertThatThrownBy(() -> assetDomain.store(upload(PNG_BYTES, "a.png", "image/png"),
                request.getReqUUID(), "intruder"))
                .isInstanceOf(ApplicationException.class)
                .hasMessageContaining("your own sale environment");

        when(callerRoleService.isAdmin("admin")).thenReturn(true);
        assertThat(assetDomain.store(upload(PNG_BYTES, "a.png", "image/png"),
                request.getReqUUID(), "admin").getState()).isEqualTo(ProductMediaAsset.STATE_READY);
    }

    @Test
    void anUploadAgainstAnUnknownOrMissingRequestIsRefused() {
        assertThatThrownBy(() -> assetDomain.store(upload(PNG_BYTES, "a.png", "image/png"),
                UUID.randomUUID().toString(), "seller"))
                .isInstanceOf(ApplicationException.class)
                .hasMessageContaining("Request not found");
        assertThatThrownBy(() -> assetDomain.store(upload(PNG_BYTES, "a.png", "image/png"), "  ", "seller"))
                .isInstanceOf(ApplicationException.class)
                .hasMessageContaining("requestUuid is required");
        // No identity means no ownership check is possible, so nothing is stored.
        assertThatThrownBy(() -> assetDomain.store(upload(PNG_BYTES, "a.png", "image/png"),
                request.getReqUUID(), ""))
                .isInstanceOf(ApplicationException.class)
                .hasMessageContaining("Sign in");
    }

    @Test
    void bindingMakesTheAssetReadableAndIsIdempotent() {
        String assetId = assetDomain.store(upload(PNG_BYTES, "a.png", "image/png"),
                request.getReqUUID(), "seller").getUuid();

        Map<String, ProductMediaAsset> bound = assetDomain.bindForRequest(List.of(assetId), request, 0, false);
        assertThat(bound.get(assetId).getState()).isEqualTo(ProductMediaAsset.STATE_BOUND);
        assertThat(bound.get(assetId).getBoundAt()).isNotNull();

        // The edit dialog resends the same reference; that must not re-stamp or
        // reject it.
        assertThat(assetDomain.bindForRequest(List.of(assetId), request, 0, false).get(assetId).getState())
                .isEqualTo(ProductMediaAsset.STATE_BOUND);
        assertThat(assetDomain.resolveForDownload(assetId).file()).exists();
    }

    @Test
    void anAssetCannotBeMountedOntoAnotherEnvironment() {
        Request other = new Request();
        other.setReqUUID(UUID.randomUUID().toString());
        other.setSellerName("somebody-else");
        requestRepository.save(other);
        String assetId = assetDomain.store(upload(PNG_BYTES, "a.png", "image/png"),
                request.getReqUUID(), "seller").getUuid();

        assertThatThrownBy(() -> assetDomain.bindForRequest(List.of(assetId), other, 0, false))
                .isInstanceOf(ApplicationException.class)
                .hasMessageContaining("different sale environment");
    }

    @Test
    void anUnknownOrLostReferenceIsReportedAsSuch() {
        assertThatThrownBy(() -> assetDomain.bindForRequest(List.of(UUID.randomUUID().toString()), request, 0, false))
                .isInstanceOf(ApplicationException.class)
                .hasMessageContaining("Uploaded media not found");

        String assetId = assetDomain.store(upload(PNG_BYTES, "a.png", "image/png"),
                request.getReqUUID(), "seller").getUuid();
        // The row survived a reboot of the temp directory it was written to.
        deleteQuietly(assetRepository.findById(assetId).orElseThrow().getStorageKey());
        assertThatThrownBy(() -> assetDomain.bindForRequest(List.of(assetId), request, 0, false))
                .isInstanceOf(ApplicationException.class)
                .hasMessageContaining("no longer available");
    }

    @Test
    void aBlankReferenceIsAValidationErrorNotAMissingFile() {
        assertThatThrownBy(() -> assetDomain.bindForRequest(List.of(" "), request, 0, false))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("reference is missing");
    }

    @Test
    void referencesAndInlineBytesShareTheCountAndVideoLimits() {
        String videoId = assetDomain.store(upload(mp4Bytes(), "clip.mp4", "video/mp4"),
                request.getReqUUID(), "seller").getUuid();

        // Six attachments is the rule whether they arrived as references or bytes,
        // so validating only half the list would let seven through.
        List<ProductMediaAssetDomain.PictureSpec> seven = List.of(
                spec(videoId), inline(INLINE_IMAGE), inline(INLINE_IMAGE), inline(INLINE_IMAGE),
                inline(INLINE_IMAGE), inline(INLINE_IMAGE), inline(INLINE_IMAGE));
        assertThatThrownBy(() -> assetDomain.validateOnly(seven, request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("at most 6 attachments");

        // And a second video cannot sneak in through the disk half.
        assertThatThrownBy(() -> assetDomain.validateOnly(List.of(spec(videoId), inline(INLINE_VIDEO)), request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("at most 1 video");
    }

    @Test
    void validateOnlyDoesNotBindAnything() {
        String assetId = assetDomain.store(upload(PNG_BYTES, "a.png", "image/png"),
                request.getReqUUID(), "seller").getUuid();

        assetDomain.validateOnly(List.of(spec(assetId)), request);

        assertThat(assetRepository.findById(assetId).orElseThrow().getState())
                .isEqualTo(ProductMediaAsset.STATE_READY);
        // A rejection before a plan slot is consumed must not cost a file either.
        assertThatThrownBy(() -> assetDomain.resolveForDownload(assetId))
                .isInstanceOf(ApplicationException.class)
                .hasMessageContaining("Media file not found");
    }

    @Test
    void draftsKeepGalleryOrderAndCarryExactlyOneRepresentation() {
        String assetId = assetDomain.store(upload(PNG_BYTES, "a.png", "image/png"),
                request.getReqUUID(), "seller").getUuid();

        List<ProductMediaAssetDomain.PictureDraft> drafts = assetDomain.toPictureDrafts(
                List.of(new ProductMediaAssetDomain.PictureSpec("first", INLINE_IMAGE, "IMAGE", null),
                        new ProductMediaAssetDomain.PictureSpec("second", null, null, assetId)),
                request);

        assertThat(drafts).hasSize(2);
        assertThat(drafts.get(0).title()).isEqualTo("first");
        assertThat(drafts.get(0).data()).isEqualTo(INLINE_IMAGE);
        assertThat(drafts.get(0).assetId()).isNull();
        assertThat(drafts.get(1).data()).isNull();
        assertThat(drafts.get(1).assetId()).isEqualTo(assetId);
        assertThat(drafts.get(1).mediaType()).isEqualTo(ProductMediaValidator.IMAGE);
        assertThat(assetRepository.findById(assetId).orElseThrow().getState())
                .isEqualTo(ProductMediaAsset.STATE_BOUND);
    }

    @Test
    void aReadPictureCarriesTheUrlOnceTheBytesAreOnDisk() {
        String assetId = assetDomain.store(upload(PNG_BYTES, "a.png", "image/png"),
                request.getReqUUID(), "seller").getUuid();
        assetDomain.bindForRequest(List.of(assetId), request, 0, false);

        Picture migrated = new Picture();
        migrated.setTitle("product-image");
        migrated.setData(INLINE_IMAGE);
        migrated.setMediaType(ProductMediaValidator.IMAGE);
        migrated.setAssetId(assetId);
        PictureDTO dto = ProductMediaAssetDomain.toDTO(migrated);
        assertThat(dto.getUrl()).isEqualTo(ProductMediaAssetDomain.CONTENT_PATH + assetId);
        assertThat(dto.getAttachmentId()).isEqualTo(assetId);
        // The legacy copy stays on the row during the migration window, so both
        // halves travel until the bytes are no longer needed.
        assertThat(dto.getData()).isEqualTo(INLINE_IMAGE);

        Picture legacy = new Picture();
        legacy.setData(INLINE_IMAGE);
        legacy.setMediaType(ProductMediaValidator.IMAGE);
        assertThat(ProductMediaAssetDomain.toDTO(legacy).getUrl()).isNull();
        assertThat(ProductMediaAssetDomain.toDTO(legacy).getData()).isEqualTo(INLINE_IMAGE);
    }

    @Test
    void anUnboundOrUnknownAssetIsNotServable() {
        assertThatThrownBy(() -> assetDomain.resolveForDownload(" "))
                .isInstanceOf(ApplicationException.class)
                .hasMessageContaining("Media file not found");
        assertThatThrownBy(() -> assetDomain.resolveForDownload(UUID.randomUUID().toString()))
                .isInstanceOf(ApplicationException.class)
                .hasMessageContaining("Media file not found");

        String ready = assetDomain.store(upload(PNG_BYTES, "a.png", "image/png"),
                request.getReqUUID(), "seller").getUuid();
        // Uploaded but never submitted: the file is on the host, and still not
        // reachable, which is what stops this being an open file host.
        assertThatThrownBy(() -> assetDomain.resolveForDownload(ready))
                .isInstanceOf(ApplicationException.class)
                .hasMessageContaining("Media file not found");
    }

    @Test
    void aStorageKeyCannotEscapeTheUploadDirectory() {
        ProductMediaAsset asset = assetDomain.store(upload(PNG_BYTES, "a.png", "image/png"),
                request.getReqUUID(), "seller");
        asset.setStorageKey("../../etc/passwd");

        assertThatThrownBy(() -> store.resolveForRead(asset.getStorageKey()))
                .isInstanceOf(ApplicationException.class)
                .hasMessageContaining("Media file not found");
        assertThat(store.exists("../../etc/passwd")).isFalse();
    }

    private static ProductMediaUploadAccumulator.Upload upload(byte[] bytes, String fileName, String contentType) {
        return new ProductMediaUploadAccumulator.Upload(bytes, fileName, contentType);
    }

    private static ProductMediaAssetDomain.PictureSpec spec(String assetId) {
        return new ProductMediaAssetDomain.PictureSpec("product-image", null, null, assetId);
    }

    private static ProductMediaAssetDomain.PictureSpec inline(String data) {
        return new ProductMediaAssetDomain.PictureSpec("product-image", data,
                data.contains("video") ? ProductMediaValidator.VIDEO : ProductMediaValidator.IMAGE, null);
    }

    /**
     * A file whose first bytes are a PNG signature, padded past the sniff window.
     */
    private static byte[] pngBytes() {
        byte[] bytes = new byte[1024];
        int[] head = { 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A };
        for (int i = 0; i < head.length; i++) {
            bytes[i] = (byte) head[i];
        }
        return bytes;
    }

    private static byte[] mp4Bytes() {
        byte[] bytes = pngBytes();
        bytes[0] = 0;
        bytes[1] = 0;
        bytes[2] = 0;
        bytes[3] = 0x18;
        bytes[4] = 'f';
        bytes[5] = 't';
        bytes[6] = 'y';
        bytes[7] = 'p';
        return bytes;
    }

    private void deleteQuietly(String storageKey) {
        try {
            Files.deleteIfExists(store.root().resolve(storageKey));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
