package com.qrpublic.apartment.saleenv.convertor;

import com.qrpublic.apartment.core.model.ProductModel;
import com.qrpublic.apartment.core.model.SaleEnvironmentModel;
import com.qrpublic.apartment.core.model.SellerModel;
import com.qrpublic.apartment.entity.Product;
import com.qrpublic.apartment.entity.Request;
import com.qrpublic.apartment.entity.SaleEnvironment;
import com.qrpublic.apartment.requestmodel.SaleEnvDTO;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Seller/admin rows need the exact product ID whose title they display. */
class SaleEnvConvertorProductIdTest {

    @Test
    void entityConversionIncludesTheDisplayedProductsId() {
        Product product = new Product();
        product.setProductId(41L);
        product.setProductName("Yoga title");
        Request request = new Request();
        request.setProducts(List.of(product));
        SaleEnvironment env = new SaleEnvironment(request);
        env.setPublicLink("token");

        SaleEnvDTO dto = SaleEnvConvertor.buildEnvDTO(env).build();

        assertThat(dto.getProductId()).isEqualTo(41L);
        assertThat(dto.getProductName()).isEqualTo("Yoga title");
    }

    @Test
    void sellerListConversionIncludesTheDisplayedProductsId() {
        Product product = new Product();
        product.setProductId(42L);
        product.setProductName("Standard title");
        Request request = new Request();
        SaleEnvironment env = new SaleEnvironment(request);
        env.setPublicLink("token");

        SaleEnvDTO dto = SaleEnvConvertor.buildEnvDTO(env, List.of(product), List.of(), 0, 1).build();

        assertThat(dto.getProductId()).isEqualTo(42L);
        assertThat(dto.getProductName()).isEqualTo("Standard title");
    }

    @Test
    void adminListConversionIncludesTheDisplayedProductsId() {
        ProductModel product = new ProductModel();
        product.setProductId(43L);
        product.setProductName("Badminton title");
        SaleEnvironmentModel model = new SaleEnvironmentModel();
        model.setRequestUUID("request-1");
        model.setPublicLink("token");
        model.setProducts(List.of(product));
        model.setSeller(new SellerModel());

        SaleEnvDTO dto = SaleEnvConvertor.buildSaleEnvDTOFromModel(model);

        assertThat(dto.getProductId()).isEqualTo(43L);
        assertThat(dto.getProductName()).isEqualTo("Badminton title");
    }

    @Test
    void rowsWithoutAProductHaveNoEditableId() {
        Request request = new Request();
        request.setProducts(List.of());
        SaleEnvironment env = new SaleEnvironment(request);
        env.setPublicLink("token");

        SaleEnvDTO dto = SaleEnvConvertor.buildEnvDTO(env).build();

        assertThat(dto.getProductId()).isNull();
        assertThat(dto.getProductName()).isEmpty();
    }
}
