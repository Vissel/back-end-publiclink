package com.qrpublic.apartment.core.service;

import com.qrpublic.apartment.core.model.PictureModel;
import com.qrpublic.apartment.core.model.ProductModel;
import com.qrpublic.apartment.entity.Picture;
import com.qrpublic.apartment.entity.Product;
import com.qrpublic.apartment.entity.ProductPictureMap;
import com.qrpublic.apartment.entity.Request;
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
        product.setListPicProMap(buildPictureMaps(product, productRequest.getImageDataList(), null));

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
        List<String> data = pictureModels.stream().map(PictureModel::getData).toList();
        List<String> mediaTypes = pictureModels.stream().map(PictureModel::getMediaType).toList();
        product.setListPicProMap(buildPictureMaps(product, data, mediaTypes));
        return product;
    }

    private List<ProductPictureMap> buildPictureMaps(Product product, List<String> data,
            List<String> declaredMediaTypes) {
        List<ProductMediaValidator.NormalizedMedia> attachments = ProductMediaValidator
                .validate(data, declaredMediaTypes);
        List<ProductPictureMap> picMapList = new ArrayList<>();
        for (ProductMediaValidator.NormalizedMedia attachment : attachments) {
            Picture picture = new Picture();
            picture.setTitle(ProductMediaValidator.VIDEO.equals(attachment.mediaType())
                    ? "product-video"
                    : "product-image");
            picture.setData(attachment.data());
            picture.setMediaType(attachment.mediaType());
            picMapList.add(new ProductPictureMap(product, picture));
        }
        return picMapList;
    }
}
