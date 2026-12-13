package com.qrpublic.apartment.saleenv.convertor;

import com.qrpublic.apartment.constant.CommonConstant;
import com.qrpublic.apartment.core.linkBuilder.LinkBuilder;
import com.qrpublic.apartment.core.model.EnvStateEnum;
import com.qrpublic.apartment.core.model.SaleEnvironmentModel;
import com.qrpublic.apartment.entity.Pricing;
import com.qrpublic.apartment.entity.Request;
import com.qrpublic.apartment.entity.SaleEnvironment;
import com.qrpublic.apartment.model.convertor.OrderConvertor;
import com.qrpublic.apartment.requestmodel.OrderDTO;
import com.qrpublic.apartment.requestmodel.PricingDTO;
import com.qrpublic.apartment.requestmodel.SaleEnvDTO;
import com.qrpublic.apartment.util.DateUtils;
import com.qrpublic.apartment.util.Utils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;

public class SaleEnvConvertor {
        public static SaleEnvDTO.SaleEnvDTOBuilder buildEnvDTO(SaleEnvironment env) {
                Request req = org.hibernate.Hibernate.isInitialized(env.getRequest()) ? env.getRequest() : null;
                String productName = CommonConstant.EMPTY;
                String productDescription = null;
                if (req != null && org.hibernate.Hibernate.isInitialized(req.getProducts())
                                && !req.getProducts().isEmpty()) {
                        productName = req.getProducts().getFirst().getProductName();
                        productDescription = req.getProducts().getFirst().getDescription();
                }
                List<OrderDTO> orders = org.hibernate.Hibernate.isInitialized(env.getListOrder())
                                ? createListOrderDTO(env.getListOrder())
                                : List.of();
                final String publicLink = publicLinkOf(env);
                return SaleEnvDTO.builder()
                                .createdAt(Utils.formatTimeStamp(env.getCreatedAt()))
                                .endedAt(DateUtils.dateToLocalTimeString(env.getEndedAt()))
                                .plannedEndedAt(DateUtils.dateToLocalTimeString(env.getWillEndedAt()))
                                .plannedStartedAt(DateUtils.dateToLocalTimeString(env.getWillStartedAt()))
                                .sellerName(req != null ? req.getSellerName() : null)
                                .productName(productName)
                                .productDescription(productDescription)
                                .productId(req != null && org.hibernate.Hibernate.isInitialized(req.getProducts())
                                                && !req.getProducts().isEmpty()
                                                                ? req.getProducts().getFirst().getProductId()
                                                                : null)
                                .publicLink(publicLink)
                                .createdBy(req != null ? req.resolveCreatorName() : null)
                                .envStatus(env.isState())
                                .orders(orders)
                                .requestUUID(req != null ? req.getReqUUID() : null);
        }

        public static SaleEnvDTO.SaleEnvDTOBuilder buildEnvDTO(SaleEnvironment env,
                        List<com.qrpublic.apartment.entity.Product> products,
                        List<com.qrpublic.apartment.entity.Order> orders,
                        int orderTotal,
                        int totalProductQuantity) {
                Request req = env.getRequest();
                String productName = CommonConstant.EMPTY;
                String productDescription = null;
                if (products != null && !products.isEmpty()) {
                        productName = products.getFirst().getProductName();
                        productDescription = products.getFirst().getDescription();
                }
                List<OrderDTO> orderDTOs = (orders != null && !orders.isEmpty())
                                ? createListOrderDTO(orders)
                                : List.of();
                final String publicLink = publicLinkOf(env);
                return SaleEnvDTO.builder()
                                .createdAt(Utils.formatTimeStamp(env.getCreatedAt()))
                                .endedAt(DateUtils.dateToLocalTimeString(env.getEndedAt()))
                                .plannedEndedAt(DateUtils.dateToLocalTimeString(env.getWillEndedAt()))
                                .plannedStartedAt(DateUtils.dateToLocalTimeString(env.getWillStartedAt()))
                                .sellerName(req != null ? req.getSellerName() : null)
                                .productName(productName)
                                .productDescription(productDescription)
                                // Same first-product convention CoreYogaEnvironmentService
                                // uses: an environment has no type column of its own.
                                .productType(products != null && !products.isEmpty()
                                                ? products.getFirst().getProductType()
                                                : null)
                                .productId(products != null && !products.isEmpty()
                                                ? products.getFirst().getProductId()
                                                : null)
                                .publicLink(publicLink)
                                .createdBy(req != null ? req.resolveCreatorName() : null)
                                .envStatus(env.isState())
                                .orders(orderDTOs)
                                .requestUUID(req != null ? req.getReqUUID() : null)
                                .orderTotal(orderTotal)
                                .totalProductQuantity(totalProductQuantity);
        }

        private static List<OrderDTO> createListOrderDTO(List<com.qrpublic.apartment.entity.Order> listOrder) {
                List<OrderDTO> orderDTOs = new ArrayList<>();
                if (listOrder != null && !listOrder.isEmpty()) {
                        String publicLink = publicLinkOf(listOrder.get(0).getSaleEnvironment());
                        listOrder.stream().forEach(
                                        o -> orderDTOs.add(OrderConvertor.createOrderDTO(o, o.getOrderedAt().getTime(),
                                                        publicLink)));
                }
                return orderDTOs;
        }

        /**
         * Shareable address of an environment: the short slug link once the row
         * has one (everything minted since changeset 053), otherwise the legacy
         * token URL so pre-backfill rows keep a working page.
         */
        private static String publicLinkOf(SaleEnvironment env) {
                return env.getSlug() != null && !env.getSlug().isBlank()
                                ? LinkBuilder.buildShortLink(env.getSlug())
                                : LinkBuilder.buildPublicLink(env.getPublicLink());
        }

        public static SaleEnvDTO buildSaleEnvDTOFromModel(SaleEnvironmentModel model) {
                List<OrderDTO> orders = model.getOrders() == null ? List.of()
                                : model.getOrders().stream()
                                                .map(o -> new OrderDTO(0, null, o.getBuyerName(), null, false, false,
                                                                null, 0, null, null))
                                                .toList();
                final String authenToken = model.getSeller().getSellerLinkModel() != null
                                ? model.getSeller().getSellerLinkModel().getToken()
                                : CommonConstant.EMPTY;
                final String sellerAuthLink = LinkBuilder.buildAuthenticationLink(model.getRequestUUID(), authenToken);
                final Date sellerAutheLinkExpire = model.getSeller().getSellerLinkModel() != null
                                ? model.getSeller().getSellerLinkModel().getExpire()
                                : null;
                final String publicLink = model.getSlug() != null && !model.getSlug().isBlank()
                                ? LinkBuilder.buildShortLink(model.getSlug())
                                : LinkBuilder.buildPublicLink(model.getPublicLink());
                return SaleEnvDTO.builder()
                                .requestUUID(model.getRequestUUID())
                                .createdAt(model.getCreatedAt())
                                .endedAt(model.getLinkEndedAt() != null ? model.getLinkEndedAt().toString() : null)
                                .plannedEndedAt(model.getPlannedEndedAt())
                                .plannedStartedAt(model.getPlannedStartedAt())
                                .sellerName(model.getSeller() != null ? model.getSeller().getName() : null)
                                .createdBy(model.getCreatedBy())
                                .sellerAuthLink(sellerAuthLink)
                                .sellerAuthLinkExpire(sellerAutheLinkExpire)
                                .publicLink(publicLink)
                                .envStatus(model.getEnvState() == EnvStateEnum.ACTIVE)
                                .productName(model.getProducts() != null && !model.getProducts().isEmpty()
                                                ? model.getProducts().getFirst().getProductName()
                                                : null)
                                .productDescription(model.getProducts() != null && !model.getProducts().isEmpty()
                                                ? model.getProducts().getFirst().getDescription()
                                                : null)
                                .productId(model.getProducts() != null && !model.getProducts().isEmpty()
                                                ? model.getProducts().getFirst().getProductId()
                                                : null)
                                .orders(orders)
                                .totalPrice(model.getTotalPrice())
                                .currency(model.getCurrency())
                                .build();
        }

        public static List<PricingDTO> toPricingDTOList(List<Pricing> pricings) {
                if (pricings == null || pricings.isEmpty()) {
                        return List.of();
                }
                return pricings.stream()
                                .map(p -> new PricingDTO(
                                                p.getDurationHours(),
                                                p.getAmount(),
                                                p.getCurrency(),
                                                Utils.formatTimeStamp(p.getCreatedAt())))
                                .toList();
        }

        public static BigDecimal calculateTotalPrice(List<Pricing> pricings) {
                if (pricings == null || pricings.isEmpty()) {
                        return BigDecimal.ZERO;
                }
                return pricings.stream()
                                .map(Pricing::getAmount)
                                .reduce(BigDecimal.ZERO, BigDecimal::add);
        }
}
