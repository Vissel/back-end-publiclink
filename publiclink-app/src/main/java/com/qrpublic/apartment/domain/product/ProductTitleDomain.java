package com.qrpublic.apartment.domain.product;

import com.qrpublic.apartment.entity.Product;
import com.qrpublic.apartment.exception.ApplicationException;
import com.qrpublic.apartment.exception.ResourceNotFoundException;
import com.qrpublic.apartment.repository.ProductRepository;
import com.qrpublic.apartment.saleenv.response.ProductTitleResponse;
import com.qrpublic.apartment.service.CallerRoleService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * Renames the product shown in a seller/admin environment list. The operation
 * is
 * intentionally independent of product type, so STANDARD, YOGA_BOOKING and
 * BADMINTON_COURT all use the same title-only API.
 */
@Slf4j
@Component
public class ProductTitleDomain {

    private static final int MAX_TITLE_LENGTH = 250;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private CallerRoleService callerRoleService;

    /**
     * Seller call: the JWT identity must own the product's request, or be an admin
     * acting for them.
     */
    @Transactional
    public ProductTitleResponse updateForSeller(Long productId, String title, String sellerUsername) {
        if (!StringUtils.hasText(sellerUsername)) {
            throw new ApplicationException("Authentication is required.", 401);
        }
        Product product = findProduct(productId);
        String owner = product.getRequest() != null ? product.getRequest().getSellerName() : null;
        if (!callerRoleService.isOwnerOrAdmin(sellerUsername, owner)) {
            throw new ApplicationException("This product belongs to another seller.", 403);
        }
        return apply(product, title, sellerUsername.trim());
    }

    /** Admin call: the gateway restricts this route to admin roles. */
    @Transactional
    public ProductTitleResponse updateForAdmin(Long productId, String title, String adminUsername) {
        if (!StringUtils.hasText(adminUsername)) {
            throw new ApplicationException("Authentication is required.", 401);
        }
        return apply(findProduct(productId), title, adminUsername.trim());
    }

    private Product findProduct(Long productId) {
        if (productId == null || productId <= 0) {
            throw new ApplicationException("Product ID is required.", 400);
        }
        return productRepository.findById(productId)
                .orElseThrow(() -> new ResourceNotFoundException("Product not found: " + productId));
    }

    private ProductTitleResponse apply(Product product, String title, String caller) {
        if (!StringUtils.hasText(title)) {
            throw new ApplicationException("Product title is required.", 400);
        }
        String cleanTitle = title.trim();
        if (cleanTitle.length() > MAX_TITLE_LENGTH) {
            throw new ApplicationException("Product title must be at most 250 characters.", 400);
        }
        product.setProductName(cleanTitle);
        productRepository.save(product);
        log.info("[{}] renamed product [{}] to '{}'", caller, product.getProductId(), cleanTitle);
        return ProductTitleResponse.builder()
                .productId(product.getProductId())
                .productName(cleanTitle)
                .build();
    }
}
