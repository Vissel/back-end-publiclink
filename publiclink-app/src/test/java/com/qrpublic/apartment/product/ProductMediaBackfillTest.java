package com.qrpublic.apartment.product;

import com.qrpublic.apartment.entity.Picture;
import com.qrpublic.apartment.entity.Product;
import com.qrpublic.apartment.entity.ProductMediaAsset;
import com.qrpublic.apartment.entity.ProductPictureMap;
import com.qrpublic.apartment.entity.Request;
import com.qrpublic.apartment.repository.PictureRepository;
import com.qrpublic.apartment.repository.ProductMediaAssetRepository;
import com.qrpublic.apartment.repository.ProductRepository;
import com.qrpublic.apartment.repository.RequestRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

/**
 * The migration that moves years of base64 out of {@code picture.data} and onto
 * the host disk. What is pinned here is the part an operator cannot afford to
 * guess: nothing is ever removed, a row the run cannot trust is left exactly as
 * it was, identical bytes are copied once, and re-running continues instead of
 * repeating.
 */
@ActiveProfiles("test")
@DataJpaTest(properties = {
        "spring.liquibase.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:product-media-backfill;DB_CLOSE_DELAY=-1;MODE=MySQL",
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
@Import({ ProductMediaBackfill.class, ProductMediaStore.class, ProductMediaPolicy.class })
class ProductMediaBackfillTest {

    @Autowired
    private ProductMediaBackfill backfill;

    @Autowired
    private ProductMediaStore store;

    @Autowired
    private ProductMediaPolicy policy;

    @Autowired
    private PictureRepository pictureRepository;

    @Autowired
    private ProductMediaAssetRepository assetRepository;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private RequestRepository requestRepository;

    @Autowired
    private EntityManager entityManager;

    private Request request;
    private Product product;

    @BeforeEach
    void oneEnvironmentWithProducts() throws IOException {
        ReflectionTestUtils.setField(policy, "configuredUploadDir",
                Files.createTempDirectory("pl-product-media-backfill").toString());
        ReflectionTestUtils.setField(policy, "maxImageBytes", (long) ProductMediaValidator.MAX_IMAGE_BYTES);
        ReflectionTestUtils.setField(policy, "maxVideoBytes", (long) ProductMediaValidator.MAX_VIDEO_BYTES);

        request = new Request();
        request.setReqUUID(UUID.randomUUID().toString());
        request.setSellerName("seller");
        requestRepository.save(request);

        product = new Product();
        product.setProductName("Legacy product");
        product.setAmount(1);
        product.setRequest(request);
        product.setListPicProMap(new ArrayList<>());
        productRepository.save(product);
    }

    @Test
    void inlineBytesMoveToDiskAndStayInTheRowAsWell() {
        Picture picture = addPicture(pngBytes(64), ProductMediaValidator.IMAGE);
        flush();

        ProductMediaBackfill.Summary summary = backfill.run(options());

        assertThat(summary.migrated()).isEqualTo(1);
        assertThat(summary.skipped()).isZero();
        Picture stored = pictureRepository.findById(picture.getPicId()).orElseThrow();
        assertThat(stored.getAssetId()).isNotNull();
        // Additive only: the legacy copy is what makes a rollback possible, and
        // what a reader falls back to if the file is ever lost.
        assertThat(stored.getData()).startsWith("data:image/png;base64,");
        ProductMediaAsset asset = assetRepository.findById(stored.getAssetId()).orElseThrow();
        assertThat(asset.getState()).isEqualTo(ProductMediaAsset.STATE_BOUND);
        assertThat(asset.getRequestUuid()).isEqualTo(request.getReqUUID());
        assertThat(asset.getMediaType()).isEqualTo(ProductMediaValidator.IMAGE);
        assertThat(asset.getSizeBytes()).isEqualTo(64);
        assertThat(store.exists(asset.getStorageKey())).isTrue();
    }

    @Test
    void aRowWhoseBytesProveNothingIsLeftAlone() {
        Picture junk = addPicture("data:image/png;base64," + base64(new byte[32]), ProductMediaValidator.IMAGE);
        Picture good = addPicture(pngBytes(24), ProductMediaValidator.IMAGE);
        flush();

        ProductMediaBackfill.Summary summary = backfill.run(options());

        assertThat(summary.migrated()).isEqualTo(1);
        assertThat(summary.skipped()).isEqualTo(1);
        assertThat(pictureRepository.findById(junk.getPicId()).orElseThrow().getAssetId()).isNull();
        assertThat(pictureRepository.findById(good.getPicId()).orElseThrow().getAssetId()).isNotNull();
    }

    @Test
    void identicalBytesAreStoredOncePerEnvironment() {
        Picture first = addPicture(pngBytes(48), ProductMediaValidator.IMAGE);
        Picture second = addPicture(pngBytes(48), ProductMediaValidator.IMAGE);
        flush();

        assertThat(backfill.run(options()).migrated()).isEqualTo(2);

        String firstAsset = pictureRepository.findById(first.getPicId()).orElseThrow().getAssetId();
        String secondAsset = pictureRepository.findById(second.getPicId()).orElseThrow().getAssetId();
        assertThat(firstAsset).isEqualTo(secondAsset);
        assertThat(assetRepository.count()).isEqualTo(1);
    }

    @Test
    void aDryRunChangesNothing() {
        Picture picture = addPicture(pngBytes(32), ProductMediaValidator.IMAGE);
        flush();

        ProductMediaBackfill.Summary summary = backfill.run(new ProductMediaBackfill.Options(50, 1_000, true));

        assertThat(summary.migrated()).isEqualTo(1);
        assertThat(summary.dryRun()).isTrue();
        assertThat(pictureRepository.findById(picture.getPicId()).orElseThrow().getAssetId()).isNull();
        assertThat(assetRepository.count()).isZero();
    }

    @Test
    void aLimitedRunResumesWhereItStopped() {
        Picture first = addPicture(pngBytes(16), ProductMediaValidator.IMAGE);
        Picture second = addPicture(pngBytes(17), ProductMediaValidator.IMAGE);
        flush();

        assertThat(backfill.run(new ProductMediaBackfill.Options(1, 1, false)).migrated()).isEqualTo(1);
        assertThat(pictureRepository.findById(second.getPicId()).orElseThrow().getAssetId()).isNull();

        // Already-migrated rows no longer match the pending predicate, so the
        // operator just runs the same command again.
        ProductMediaBackfill.Summary resumed = backfill.run(options());
        assertThat(resumed.migrated()).isEqualTo(1);
        assertThat(pictureRepository.findById(first.getPicId()).orElseThrow().getAssetId()).isNotNull();
        assertThat(pictureRepository.findById(second.getPicId()).orElseThrow().getAssetId()).isNotNull();
        assertThat(assetRepository.count()).isEqualTo(2);
    }

    @Test
    void aLegacyRowBiggerThanTheCurrentCapKeepsItsBytesInline() {
        Picture oversized = addPicture("data:image/png;base64,"
                + base64(pngBytes(ProductMediaValidator.MAX_IMAGE_BYTES + 1)), ProductMediaValidator.IMAGE);
        flush();

        assertThat(backfill.run(options()).skipped()).isEqualTo(1);
        assertThat(pictureRepository.findById(oversized.getPicId()).orElseThrow().getAssetId()).isNull();
        assertThat(assetRepository.count()).isZero();
    }

    @Test
    void theCommandLineIsTheOnlyThingThatTurnsThisOn() {
        assertThat(ProductMediaBackfill.isRequested(new String[] { "--backfill-product-media" })).isTrue();
        assertThat(ProductMediaBackfill.isRequested(new String[] { "--server.port=9080" })).isFalse();

        ProductMediaBackfill.Options parsed = ProductMediaBackfill.optionsFrom(
                new String[] { "--backfill-product-media", "--backfill-batch-size=25", "--backfill-dry-run" });
        assertThat(parsed.batchSize()).isEqualTo(25);
        assertThat(parsed.dryRun()).isTrue();
        assertThat(parsed.maxRows()).isPositive();

        assertThatIllegalArgumentException()
                .isThrownBy(() -> ProductMediaBackfill.optionsFrom(new String[] { "--backfill-batch-size=0" }));
    }

    private ProductMediaBackfill.Options options() {
        return new ProductMediaBackfill.Options(50, 1_000, false);
    }

    private Picture addPicture(byte[] bytes, String mediaType) {
        return addPicture("data:" + (ProductMediaValidator.VIDEO.equals(mediaType) ? "video/mp4" : "image/png")
                + ";base64," + base64(bytes), mediaType);
    }

    /** A picture as the legacy writer stored it: the payload string, unparsed. */
    private Picture addPicture(String data, String mediaType) {
        Picture picture = new Picture();
        picture.setTitle(ProductMediaValidator.VIDEO.equals(mediaType) ? "product-video" : "product-image");
        picture.setData(data);
        picture.setMediaType(mediaType);
        product.getListPicProMap().add(new ProductPictureMap(product, picture));
        return picture;
    }

    private void flush() {
        entityManager.flush();
        entityManager.clear();
    }

    private static String base64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }

    /** A PNG-shaped blob of the requested length. */
    private static byte[] pngBytes(int length) {
        byte[] bytes = new byte[length];
        Arrays.fill(bytes, (byte) 0x20);
        int[] head = { 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A };
        for (int i = 0; i < head.length && length > i; i++) {
            bytes[i] = (byte) head[i];
        }
        return bytes;
    }
}
