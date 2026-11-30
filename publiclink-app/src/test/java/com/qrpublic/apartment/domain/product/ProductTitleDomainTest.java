package com.qrpublic.apartment.domain.product;

import com.qrpublic.apartment.entity.Product;
import com.qrpublic.apartment.entity.Request;
import com.qrpublic.apartment.exception.ApplicationException;
import com.qrpublic.apartment.exception.ResourceNotFoundException;
import com.qrpublic.apartment.repository.ProductRepository;
import com.qrpublic.apartment.saleenv.response.ProductTitleResponse;
import com.qrpublic.apartment.service.CallerRoleService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Objects;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The title-only API must work for every product type, while the seller route
 * remains scoped to the JWT owner and the admin route remains unrestricted by
 * ownership (the gateway supplies the admin-role check).
 */
@ExtendWith(MockitoExtension.class)
class ProductTitleDomainTest {

    @Mock
    private ProductRepository productRepository;
    @Mock
    private CallerRoleService callerRoleService;
    @InjectMocks
    private ProductTitleDomain domain;

    /**
     * The seller route asks the role service whether the caller may act for the
     * owner; these tests are about owners, so equality is the answer.
     */
    @BeforeEach
    void ownerCountsAsTheSeller() {
        lenient().when(callerRoleService.isOwnerOrAdmin(any(), any()))
                .thenAnswer(call -> Objects.equals(call.getArgument(0), call.getArgument(1)));
    }

    private Product product(String owner, String type) {
        Request request = new Request();
        request.setSellerName(owner);
        Product product = new Product();
        product.setProductId(7L);
        product.setProductName("Sale Space micro user 01 name");
        product.setProductType(type);
        product.setAmount(3);
        product.setPrice(12.5);
        product.setRequest(request);
        return product;
    }

    @ParameterizedTest
    @ValueSource(strings = { "STANDARD", "YOGA_BOOKING", "BADMINTON_COURT" })
    void sellerCanRenameEveryProductTypeWithoutChangingOtherFields(String type) {
        Product product = product("seller01", type);
        when(productRepository.findById(7L)).thenReturn(Optional.of(product));

        ProductTitleResponse result = domain.updateForSeller(7L, "  New product title  ", "seller01");

        assertThat(result.getProductId()).isEqualTo(7L);
        assertThat(result.getProductName()).isEqualTo("New product title");
        assertThat(product.getProductName()).isEqualTo("New product title");
        assertThat(product.getProductType()).isEqualTo(type);
        assertThat(product.getAmount()).isEqualTo(3);
        assertThat(product.getPrice()).isEqualTo(12.5);
        verify(productRepository).save(product);
    }

    @Test
    void sellerCannotRenameAnotherSellersProduct() {
        when(productRepository.findById(7L)).thenReturn(Optional.of(product("seller02", "STANDARD")));

        assertThatThrownBy(() -> domain.updateForSeller(7L, "Stolen title", "seller01"))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode").isEqualTo(403);
        verify(productRepository, never()).save(any());
    }

    @Test
    void adminCanRenameAProductRegardlessOfTypeOrOwner() {
        Product product = product("seller02", "YOGA_BOOKING");
        when(productRepository.findById(7L)).thenReturn(Optional.of(product));

        ProductTitleResponse result = domain.updateForAdmin(7L, "Admin title", "admin01");

        assertThat(result.getProductName()).isEqualTo("Admin title");
        verify(productRepository).save(product);
    }

    @Test
    void blankTitleIsRejectedBeforeAnythingIsWritten() {
        when(productRepository.findById(7L)).thenReturn(Optional.of(product("seller01", "STANDARD")));

        assertThatThrownBy(() -> domain.updateForSeller(7L, "   ", "seller01"))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode").isEqualTo(400);
        verify(productRepository, never()).save(any());
    }

    @Test
    void titleLongerThanTheDatabaseColumnIsRejected() {
        when(productRepository.findById(7L)).thenReturn(Optional.of(product("seller01", "STANDARD")));

        assertThatThrownBy(() -> domain.updateForSeller(7L, "x".repeat(251), "seller01"))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode").isEqualTo(400);
        verify(productRepository, never()).save(any());
    }

    @Test
    void unknownProductIsNotFound() {
        when(productRepository.findById(7L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> domain.updateForAdmin(7L, "Title", "admin01"))
                .isInstanceOf(ResourceNotFoundException.class)
                .extracting("errorCode").isEqualTo(404);
    }

    @Test
    void adminCallerMayUseTheSellerRouteForAnyOwner() {
        Product product = product("seller02", "YOGA_BOOKING");
        when(productRepository.findById(7L)).thenReturn(Optional.of(product));
        when(callerRoleService.isOwnerOrAdmin("admin01", "seller02")).thenReturn(true);

        ProductTitleResponse result = domain.updateForSeller(7L, "Admin title", "admin01");

        assertThat(result.getProductName()).isEqualTo("Admin title");
        verify(productRepository).save(product);
    }

    @Test
    void missingSellerIdentityIsRejectedBeforeLookup() {
        assertThatThrownBy(() -> domain.updateForSeller(7L, "Title", ""))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode").isEqualTo(401);
        verify(productRepository, never()).findById(any());
    }

    @Test
    void missingAdminIdentityIsRejectedBeforeLookup() {
        assertThatThrownBy(() -> domain.updateForAdmin(7L, "Title", null))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode").isEqualTo(401);
        verify(productRepository, never()).findById(any());
    }
}
