package com.qrpublic.apartment.core.service;

import com.qrpublic.apartment.core.model.PictureModel;
import com.qrpublic.apartment.core.model.ProductModel;
import com.qrpublic.apartment.entity.Picture;
import com.qrpublic.apartment.entity.Product;
import com.qrpublic.apartment.entity.ProductPictureMap;
import com.qrpublic.apartment.entity.Request;
import com.qrpublic.apartment.product.ProductMediaAssetDomain;
import com.qrpublic.apartment.product.ProductMediaValidator;
import com.qrpublic.apartment.product.request.CreateProductRequest;
import com.qrpublic.apartment.repository.ProductRepository;
import com.qrpublic.apartment.repository.RequestRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@Slf4j
@Service
public class CoreProductService {
    @Autowired
    ProductRepository productRepository;

    @Autowired
    RequestRepository requestRepository;

    /**
     * Resolves and binds the media a product is created or saved with, so the
     * attachment rules and the asset rows are handled in one place for both
     * write paths.
     */
    @Autowired
    ProductMediaAssetDomain productMediaAssetDomain;

    public List<Product> getProductsByRequest(Request request) {
        return productRepository.findProductsByRequest(request);
    }

    /**
     * Get products with their pictures by request ID.
     * Uses LEFT JOIN FETCH to eagerly load pictures.
     */
    public List<Product> getProductsWithPicturesByRequestId(Long requestId) {
        return productRepository.findProductsWithPicturesByRequestId(requestId);
    }

    public Map<Long, List<Product>> getProductsMapByRequestIds(List<Long> requestIds) {
        return productRepository.findProductsByRequestIds(requestIds).stream()
                .collect(Collectors.groupingBy(p -> p.getRequest().getReqId()));
    }

    /**
     * Persist a Product entity with its associated media.
     * Cascade rules handle saving ProductPictureMap and Picture entities.
     */
    public Product saveProduct(CreateProductRequest productRequest, Request requestEntity) {
        Product product = new Product();
        product.setProductName(productRequest.getName());
        product.setDescription(productRequest.getDescription());
        product.setAmount(productRequest.getQuantity());
        product.setPrice(productRequest.getPrice());
        product.setRequest(requestEntity);
        product.setListPicProMap(buildPictureMaps(product, specsOf(productRequest), requestEntity));

        productRepository.save(product);
        log.info("Saved product '{}' with {} attachment(s) for request: {}",
                product.getProductName(), product.getListPicProMap().size(), requestEntity.getReqUUID());
        return product;
    }

    /**
     * Create a product with media for a given request.
     * The pessimistic request lock and transaction keep validation and persistence
     * atomic.
     */
    @Transactional
    public Product createProductProdImage(long requestId, ProductModel productModel) {
        Optional<Request> requestOpt = requestRepository.findByIdForUpdate(requestId);
        if (requestOpt.isEmpty()) {
            throw new IllegalArgumentException("Request not found with UUID: " + requestId);
        }
        Request requestEntity = requestOpt.get();
        Product product = buildProductEntityForNew(productModel, requestEntity);
        return productRepository.save(product);
    }

    /**
     * Build the Product entity with all relationships. Validation is deliberately
     * repeated here so direct service callers cannot bypass the media limits.
     */
    private Product buildProductEntityForNew(ProductModel productModel, Request requestEntity) {
        Product product = new Product();
        product.setProductName(productModel.getProductName());
        product.setDescription(productModel.getDescription());
        product.setTotal_amount(productModel.getQuantity());
        product.setPrice(productModel.getPrice());
        if (productModel.getProductType() != null && !productModel.getProductType().isBlank()) {
            product.setProductType(productModel.getProductType());
        }
        product.setRequest(requestEntity);

        List<PictureModel> pictureModels = productModel.getPictureModels() == null
                ? List.of()
                : productModel.getPictureModels();
        List<ProductMediaAssetDomain.PictureSpec> specs = pictureModels.stream()
                .map(model -> new ProductMediaAssetDomain.PictureSpec(null, model.getData(),
                        model.getMediaType(), model.getAttachmentId()))
                .toList();
        product.setListPicProMap(buildPictureMaps(product, specs, requestEntity));
        return product;
    }

    /**
     * The create payload's gallery as ordered specs. {@link
     * CreateProductRequest#resolvedMedia()} picks the new reference list or the
     * legacy inline list, so the two shapes are interpreted in one place.
     */
    private List<ProductMediaAssetDomain.PictureSpec> specsOf(CreateProductRequest productRequest) {
        return productRequest.resolvedMedia().stream()
                .map(item -> new ProductMediaAssetDomain.PictureSpec(null, item.getData(),
                        item.getMediaType(), item.getAttachmentId()))
                .toList();
    }

    private List<ProductPictureMap> buildPictureMaps(Product product,
            List<ProductMediaAssetDomain.PictureSpec> specs, Request requestEntity) {
        List<ProductPictureMap> picMapList = new ArrayList<>();
        for (ProductMediaAssetDomain.PictureDraft draft : productMediaAssetDomain.toPictureDrafts(specs,
                requestEntity)) {
            Picture picture = new Picture();
            picture.setTitle(titleOf(draft));
            // Exactly one half is ever set: an asset reference leaves the row
            // without bytes, which is the whole point of the change.
            picture.setData(draft.data());
            picture.setAssetId(draft.assetId());
            picture.setMediaType(draft.mediaType());
            picMapList.add(new ProductPictureMap(product, picture));
        }
        return picMapList;
    }

    private static String titleOf(ProductMediaAssetDomain.PictureDraft draft) {
        if (draft.title() != null && !draft.title().isBlank()) {
            return draft.title();
        }
        return ProductMediaValidator.VIDEO.equals(draft.mediaType()) ? "product-video" : "product-image";
    }
}
