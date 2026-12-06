package com.qrpublic.apartment.saleenv.impl;

import com.qrpublic.apartment.core.service.CoreProductService;
import com.qrpublic.apartment.core.service.CoreRequestService;
import com.qrpublic.apartment.core.service.CoreTimezoneService;
import com.qrpublic.apartment.core.service.CoreUserService;
import com.qrpublic.apartment.core.model.PictureModel;
import com.qrpublic.apartment.core.model.ProductModel;
import com.qrpublic.apartment.core.model.UserModel;
import com.qrpublic.apartment.domain.transferinfo.EnvironmentTransferDomain;
import com.qrpublic.apartment.entity.Picture;
import com.qrpublic.apartment.entity.Product;
import com.qrpublic.apartment.entity.ProductPictureMap;
import com.qrpublic.apartment.entity.Request;
import com.qrpublic.apartment.entity.SaleEnvironment;
import com.qrpublic.apartment.integration.SecurityCheckClient;
import com.qrpublic.apartment.product.ProductMediaAssetDomain;
import com.qrpublic.apartment.product.ProductMediaPolicy;
import com.qrpublic.apartment.product.ProductMediaStore;
import com.qrpublic.apartment.repository.ProductRepository;
import com.qrpublic.apartment.repository.SaleEnvironmentRepository;
import com.qrpublic.apartment.requestmodel.PictureDTO;
import com.qrpublic.apartment.requestmodel.ProductDTO;
import com.qrpublic.apartment.requestmodel.ProductPictureRequest;
import com.qrpublic.apartment.requestmodel.UpdateProductRequest;
import com.qrpublic.apartment.saleenv.response.GetSaleSpaceResponse;
import com.qrpublic.apartment.service.CallerRoleService;
import com.qrpublic.apartment.service.LinkService;
import com.qrpublic.apartment.template.service.PublicLinkServiceTemplate;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ActiveProfiles("test")
@DataJpaTest(properties = {
                "spring.liquibase.enabled=false",
                "spring.datasource.url=jdbc:h2:mem:product-update;DB_CLOSE_DELAY=-1;MODE=MySQL",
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
@Import({ SaleSpaceServiceImpl.class, CoreProductService.class,
                ProductMediaAssetDomain.class, ProductMediaStore.class, ProductMediaPolicy.class })
class SaleSpaceServiceImplTest {

        private static final String IMAGE_DATA = "data:image/png;base64,aW1hZ2U=";
        private static final String VIDEO_DATA = "data:video/mp4;base64,dmlkZW8=";

        @Autowired
        private SaleSpaceServiceImpl saleSpaceService;

        @Autowired
        private CoreProductService coreProductService;

        @Autowired
        private ProductRepository productRepository;

        @Autowired
        private EntityManager entityManager;

        @MockitoBean
        private PublicLinkServiceTemplate publicLinkServiceTemplate;
        @MockitoBean
        private LinkService linkService;
        @MockitoBean
        private CoreRequestService coreRequestService;
        @MockitoBean
        private CoreUserService coreUserService;
        @MockitoBean
        private SaleEnvironmentRepository saleEnvironmentRepository;
        @MockitoBean
        private CoreTimezoneService coreTimezoneService;
        @MockitoBean
        private SecurityCheckClient securityCheckClient;
        @MockitoBean
        private EnvironmentTransferDomain environmentTransferDomain;
        @MockitoBean
        private CallerRoleService callerRoleService;

        private Product product;
        private Picture oldPicture;
        private Request request;

        @BeforeEach
        void setUp() {
                when(linkService.validateLink("valid-token")).thenReturn(true);

                request = new Request();
                request.setReqUUID(UUID.randomUUID().toString());
                request.setSellerName("seller");
                entityManager.persist(request);

                product = new Product();
                product.setProductName("Old name");
                product.setAmount(5);
                product.setPrice(100.0);
                product.setUnit("VND");
                product.setRequest(request);
                product.setListPicProMap(new ArrayList<>());

                oldPicture = new Picture();
                oldPicture.setTitle("old-image");
                oldPicture.setData(IMAGE_DATA);
                product.getListPicProMap().add(new ProductPictureMap(product, oldPicture));
                entityManager.persist(product);
                entityManager.flush();
        }

        @Test
        void updateProductCommitsWhenPicturesAreUnchanged() {
                UpdateProductRequest request = updateRequest(null);

                assertThat(saleSpaceService.updateProduct(request)).isTrue();
                entityManager.flush();
                entityManager.clear();

                Product updated = productRepository.findByIdWithPicMaps(product.getProductId()).orElseThrow();
                assertThat(updated.getProductName()).isEqualTo("Updated name");
                assertThat(updated.getDescription()).isEqualTo("Updated description");
                assertThat(updated.getAmount()).isEqualTo(8);
                assertThat(updated.getPrice()).isEqualTo(250.0);
                assertThat(updated.getUnit()).isEqualTo("cái");
                assertThat(updated.getListPicProMap()).hasSize(1);
                assertThat(updated.getListPicProMap().getFirst().getPicture().getPicId())
                                .isEqualTo(oldPicture.getPicId());
                assertThat(updated.getListPicProMap().getFirst().getPicture().getMediaType()).isEqualTo("IMAGE");
        }

        @Test
        void updateProductReplacesPicturesWithoutDereferencingManagedCollection() {
                UpdateProductRequest request = updateRequest(List.of(
                                new ProductPictureRequest("product-image", IMAGE_DATA)));

                assertThat(saleSpaceService.updateProduct(request)).isTrue();
                entityManager.flush();
                entityManager.clear();

                Product updated = productRepository.findByIdWithPicMaps(product.getProductId()).orElseThrow();
                assertThat(updated.getListPicProMap()).hasSize(1);
                Picture replacement = updated.getListPicProMap().getFirst().getPicture();
                assertThat(replacement.getPicId()).isNotEqualTo(oldPicture.getPicId());
                assertThat(replacement.getData()).isEqualTo(IMAGE_DATA);
                assertThat(replacement.getMediaType()).isEqualTo("IMAGE");
                assertThat(entityManager.find(Picture.class, oldPicture.getPicId())).isNull();
        }

        @Test
        void updateProductPersistsDescriptionAndVideoMetadataInReadResponse() {
                UpdateProductRequest request = updateRequest(List.of(
                                new ProductPictureRequest("product-image", IMAGE_DATA, "IMAGE"),
                                new ProductPictureRequest("product-video", VIDEO_DATA, "VIDEO")));

                assertThat(saleSpaceService.updateProduct(request)).isTrue();
                entityManager.flush();
                entityManager.clear();

                Product updated = productRepository.findByIdWithPicMaps(product.getProductId()).orElseThrow();
                @SuppressWarnings("unchecked")
                // Legacy read: an empty media map still means "use the entities".
                List<ProductDTO> response = (List<ProductDTO>) ReflectionTestUtils
                                .invokeMethod(saleSpaceService, "toProductDTOs", List.of(updated), Map.of(), false);
                assertThat(response).hasSize(1);
                assertThat(response.getFirst().getDescription()).isEqualTo("Updated description");
                assertThat(response.getFirst().getListPicProMap())
                                .extracting(PictureDTO::getMediaType).containsExactly("IMAGE", "VIDEO");
        }

        @Test
        void updateProductRejectsTwoVideosBeforeMutatingManagedCollection() {
                UpdateProductRequest request = updateRequest(List.of(
                                new ProductPictureRequest("one", VIDEO_DATA, "VIDEO"),
                                new ProductPictureRequest("two", VIDEO_DATA, "VIDEO")));

                assertThatThrownBy(() -> saleSpaceService.updateProduct(request))
                                .isInstanceOf(IllegalArgumentException.class)
                                .hasMessageContaining("at most 1 video");
                assertThat(product.getListPicProMap()).hasSize(1);
        }

        @Test
        void updateProductCanRemoveAllPictures() {
                UpdateProductRequest request = updateRequest(List.of());

                assertThat(saleSpaceService.updateProduct(request)).isTrue();
                entityManager.flush();
                entityManager.clear();

                Product updated = productRepository.findByIdWithPicMaps(product.getProductId()).orElseThrow();
                assertThat(updated.getListPicProMap()).isEmpty();
                assertThat(entityManager.find(Picture.class, oldPicture.getPicId())).isNull();
        }

        @Test
        void updateProductSetsTheSellableTotalWithoutTreatingAmountAsStock() {
                UpdateProductRequest request = updateRequest(null);
                request.setTotalAmount(15);

                assertThat(saleSpaceService.updateProduct(request)).isTrue();
                entityManager.flush();
                entityManager.clear();

                Product updated = productRepository.findByIdWithPicMaps(product.getProductId()).orElseThrow();
                assertThat(updated.getTotal_amount()).isEqualTo(15);
                assertThat(updated.getAmount()).isEqualTo(8);
        }

        @Test
        void createProductPersistsDescriptionAndInfersVideoMetadata() {
                PictureModel image = new PictureModel();
                image.setData(IMAGE_DATA);
                PictureModel video = new PictureModel();
                video.setData(VIDEO_DATA);
                ProductModel model = new ProductModel();
                model.setProductName("Created");
                model.setDescription("Created description");
                model.setQuantity(3);
                model.setPrice(50.0);
                model.setProductType("STANDARD");
                model.setPictureModels(List.of(image, video));

                Product created = coreProductService.createProductProdImage(request.getReqId(), model);
                entityManager.flush();
                entityManager.clear();

                Product reloaded = productRepository.findByIdWithPicMaps(created.getProductId()).orElseThrow();
                assertThat(reloaded.getDescription()).isEqualTo("Created description");
                assertThat(reloaded.getProductType()).isEqualTo("STANDARD");
                assertThat(reloaded.getListPicProMap()).extracting(map -> map.getPicture().getMediaType())
                                .containsExactly("IMAGE", "VIDEO");
        }

        @Test
        void createProductRejectsOversizeDecodedImageBytes() {
                String oversized = "data:image/png;base64," + Base64.getEncoder()
                                .encodeToString(new byte[1_500_001]);
                PictureModel image = new PictureModel();
                image.setData(oversized);
                ProductModel model = new ProductModel();
                model.setProductName("Too large");
                model.setPictureModels(List.of(image));

                assertThatThrownBy(() -> coreProductService.createProductProdImage(request.getReqId(), model))
                                .isInstanceOf(IllegalArgumentException.class)
                                .hasMessageContaining("1.5 MB image");
                assertThat(productRepository.count()).isEqualTo(1);
        }

        @Test
        void saleSpaceResponseExposesLinkOwnerUsernameForClientSideOwnershipChecks() {
                UserModel userModel = UserModel.builder()
                                .username("seller")
                                .name("Seller display name")
                                .build();
                SaleEnvironment environment = new SaleEnvironment(request);

                GetSaleSpaceResponse response = ReflectionTestUtils.invokeMethod(
                                saleSpaceService,
                                "buildGetSaleSpaceResponse",
                                environment,
                                List.of(),
                                List.of(product),
                                userModel,
                                false,
                                request.getReqUUID(),
                                Map.of());

                assertThat(response).isNotNull();
                assertThat(response.getSellerFullName()).isEqualTo("Seller display name");
                assertThat(response.getSellerUsername()).isEqualTo("seller");
        }

        @Test
        void aReferenceReadServesUrlsWithoutReadingTheStoredBytes() {
                oldPicture.setAssetId(UUID.randomUUID().toString());
                entityManager.flush();

                Map<Long, List<PictureDTO>> media = referenceMedia();

                PictureDTO dto = media.get(product.getProductId()).getFirst();
                assertThat(dto.getAttachmentId()).isEqualTo(oldPicture.getAssetId());
                assertThat(dto.getUrl()).isEqualTo(ProductMediaAssetDomain.CONTENT_PATH + oldPicture.getAssetId());
                assertThat(dto.getMediaType()).isEqualTo("IMAGE");
                // The whole point of the mode: no base64 in the response, so no LONGTEXT read.
                assertThat(dto.getData()).isNull();
        }

        @Test
        void aReferenceReadFallsBackToTheBytesOfAnUnmigratedRow() {
                Picture legacy = new Picture();
                legacy.setTitle("legacy-image");
                legacy.setData(IMAGE_DATA);
                legacy.setMediaType("IMAGE");
                product.getListPicProMap().add(new ProductPictureMap(product, legacy));
                entityManager.flush();

                List<PictureDTO> pictures = referenceMedia().get(product.getProductId());

                assertThat(pictures).hasSize(2);
                assertThat(pictures.get(0).getUrl()).isNull();
                assertThat(pictures.get(0).getData()).isEqualTo(IMAGE_DATA);
                assertThat(pictures.get(1).getData()).isEqualTo(IMAGE_DATA);
        }

        /**
         * The production 500: a reference-mode read with no media rows at all used
         * to fall back to the lazy entity collection, which no longer has a session
         * behind it - LazyInitializationException, surfaced as an empty 500 body.
         */
        @Test
        void aReferenceReadWithoutMediaRowsDoesNotTouchTheLazyGallery() {
                GetSaleSpaceResponse response = ReflectionTestUtils.invokeMethod(
                                saleSpaceService,
                                "buildGetSaleSpaceResponse",
                                new SaleEnvironment(request),
                                List.of(),
                                List.of(product),
                                null,
                                false,
                                request.getReqUUID(),
                                Map.of(),
                                true);

                assertThat(response.getListProduct()).hasSize(1);
                assertThat(response.getListProduct().getFirst().getListPicProMap()).isEmpty();
        }

        @Test
        void aRequestWithoutProductsReportsZeroAvailableInsteadOfThrowing() {
                GetSaleSpaceResponse response = ReflectionTestUtils.invokeMethod(
                                saleSpaceService,
                                "buildGetSaleSpaceResponse",
                                new SaleEnvironment(request),
                                List.of(),
                                List.of(),
                                null,
                                false,
                                request.getReqUUID(),
                                Map.of(),
                                true);

                assertThat(response.getListProduct()).isEmpty();
                assertThat(response.getAvailableAmount()).isZero();
        }

        @SuppressWarnings("unchecked")
        private Map<Long, List<PictureDTO>> referenceMedia() {
                return (Map<Long, List<PictureDTO>>) ReflectionTestUtils
                                .invokeMethod(saleSpaceService, "buildReferenceMedia", request.getReqId());
        }

        private UpdateProductRequest updateRequest(List<ProductPictureRequest> pictures) {
                UpdateProductRequest request = new UpdateProductRequest();
                request.setToken("valid-token");
                request.setProductId(product.getProductId());
                request.setProductName("Updated name");
                request.setDescription("Updated description");
                request.setAmount(8);
                request.setPrice(250.0);
                request.setUnit("cái");
                request.setListPicProMap(pictures);
                return request;
        }
}
