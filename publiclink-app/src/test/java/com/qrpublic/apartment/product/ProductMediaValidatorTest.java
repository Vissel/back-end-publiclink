package com.qrpublic.apartment.product;

import com.qrpublic.apartment.core.model.ProductModel;
import com.qrpublic.apartment.product.request.CreateProductRequest;
import com.qrpublic.apartment.saleenv.impl.SaleEnvironmentServiceImpl;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Base64;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProductMediaValidatorTest {

    @Test
    void createRequestConversionCarriesDescriptionAndMediaMetadata() {
        CreateProductRequest request = new CreateProductRequest();
        request.setName("Standard product");
        request.setDescription("Persisted description");
        request.setQuantity(2);
        request.setPrice(10.0);
        request.setImageDataList(List.of(
                "data:image/png;base64," + Base64.getEncoder().encodeToString(new byte[] { 1 }),
                "data:video/mp4;base64," + Base64.getEncoder().encodeToString(new byte[] { 2 })));

        ProductModel model = (ProductModel) ReflectionTestUtils.invokeMethod(
                new SaleEnvironmentServiceImpl(), "convertToProductModel", request);

        assertThat(model.getDescription()).isEqualTo("Persisted description");
        assertThat(model.getPictureModels()).extracting(com.qrpublic.apartment.core.model.PictureModel::getMediaType)
                .containsExactly("IMAGE", "VIDEO");
    }

    @Test
    void infersImageAndVideoTypesAndAcceptsSixAttachments() {
        String image = uri("image/png", new byte[] { 1 });
        String video = uri("video/mp4", new byte[] { 2 });

        List<ProductMediaValidator.NormalizedMedia> result = ProductMediaValidator.validate(List.of(
                image, image, image, image, image, video));

        assertThat(result).hasSize(6);
        assertThat(result).extracting(ProductMediaValidator.NormalizedMedia::mediaType)
                .containsExactly("IMAGE", "IMAGE", "IMAGE", "IMAGE", "IMAGE", "VIDEO");
    }

    @Test
    void rejectsMoreThanSixAttachments() {
        assertThatThrownBy(() -> ProductMediaValidator.validate(Collections.nCopies(7, image(1))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("at most 6");
    }

    @Test
    void rejectsMoreThanOneVideo() {
        assertThatThrownBy(() -> ProductMediaValidator.validate(List.of(video(1), video(2))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("at most 1 video");
    }

    @Test
    void enforcesDecodedImageLimitAtTheBoundary() {
        assertThat(ProductMediaValidator.validate(List.of(image(1_500_000)))).hasSize(1);
        assertThatThrownBy(() -> ProductMediaValidator.validate(List.of(image(1_500_001))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("1.5 MB image");
    }

    @Test
    void enforcesDecodedVideoLimitAtTheBoundary() {
        assertThat(ProductMediaValidator.validate(List.of(video(5_000_000)))).hasSize(1);
        assertThatThrownBy(() -> ProductMediaValidator.validate(List.of(video(5_000_001))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("5 MB video");
    }

    @Test
    void rejectsInvalidBase64InsteadOfTrustingDeclaredSize() {
        assertThatThrownBy(() -> ProductMediaValidator.validate(List.of("data:image/png;base64,%%%")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("invalid base64");
    }

    @Test
    void rejectsMismatchedAndUnsupportedMediaTypes() {
        assertThatThrownBy(() -> ProductMediaValidator.validate(
                List.of(uri("video/mp4", new byte[] { 1 })), List.of("IMAGE")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("mismatched");
        assertThatThrownBy(() -> ProductMediaValidator.validate(List.of("data:application/pdf;base64,YQ==")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unsupported MIME");
    }

    private static String image(int bytes) {
        return uri("image/png", new byte[bytes]);
    }

    private static String video(int bytes) {
        return uri("video/mp4", new byte[bytes]);
    }

    private static String uri(String mimeType, byte[] bytes) {
        return "data:" + mimeType + ";base64," + Base64.getEncoder().encodeToString(bytes);
    }
}
