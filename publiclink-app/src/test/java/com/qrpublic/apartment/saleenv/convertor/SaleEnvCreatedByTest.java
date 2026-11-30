package com.qrpublic.apartment.saleenv.convertor;

import com.qrpublic.apartment.core.model.SaleEnvironmentModel;
import com.qrpublic.apartment.core.model.SellerModel;
import com.qrpublic.apartment.entity.Request;
import com.qrpublic.apartment.entity.SaleEnvironment;
import com.qrpublic.apartment.entity.User;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * "Created by" must be whoever actually generated the link. It used to be the
 * literal "Jade" on the admin list path while the column behind it stayed NULL,
 * so every row claimed the same creator.
 */
class SaleEnvCreatedByTest {

    @Test
    void adminListReportsTheRecordedCreator() {
        SaleEnvironmentModel model = environmentModel("thachnn");

        assertThat(SaleEnvConvertor.buildSaleEnvDTOFromModel(model).getCreatedBy()).isEqualTo("thachnn");
    }

    @Test
    void adminListLeavesAnUnknownCreatorEmptyRatherThanInventingOne() {
        SaleEnvironmentModel model = environmentModel(null);

        assertThat(SaleEnvConvertor.buildSaleEnvDTOFromModel(model).getCreatedBy()).isNull();
    }

    @Test
    void recordedCallerWinsOverTheLegacyForeignKey() {
        Request request = new Request();
        request.setCreatedByUsername("seller01");
        request.setCreatedBy(legacyCreator("Legacy Admin"));

        assertThat(request.resolveCreatorName()).isEqualTo("seller01");
    }

    @Test
    void rowsFromBeforeTheColumnFallBackToTheForeignKeyName() {
        Request request = new Request();
        request.setCreatedBy(legacyCreator("Legacy Admin"));

        assertThat(request.resolveCreatorName()).isEqualTo("Legacy Admin");
    }

    @Test
    void aBlankCallerIsTreatedAsNoCreator() {
        Request request = new Request();
        request.setCreatedByUsername("   ");

        assertThat(request.resolveCreatorName()).isNull();
    }

    /**
     * Both entity paths feed the detail page and the seller list; they must agree
     * with the admin list.
     */
    @Test
    void entityPathsExposeTheSameCreator() {
        Request request = new Request();
        request.setCreatedByUsername("seller01");
        // buildEnvDTO inspects the request's products; a plain POJO has none unless
        // set.
        request.setProducts(List.of());
        SaleEnvironment env = new SaleEnvironment(request);
        env.setPublicLink("token");

        assertThat(SaleEnvConvertor.buildEnvDTO(env).build().getCreatedBy()).isEqualTo("seller01");
        assertThat(SaleEnvConvertor.buildEnvDTO(env, List.of(), List.of(), 0, 0).build().getCreatedBy())
                .isEqualTo("seller01");
    }

    private SaleEnvironmentModel environmentModel(String createdBy) {
        SaleEnvironmentModel model = new SaleEnvironmentModel();
        model.setRequestUUID("request-1");
        model.setPublicLink("token");
        model.setSeller(new SellerModel());
        model.setCreatedBy(createdBy);
        return model;
    }

    private User legacyCreator(String name) {
        User user = new User();
        user.setName(name);
        return user;
    }
}
