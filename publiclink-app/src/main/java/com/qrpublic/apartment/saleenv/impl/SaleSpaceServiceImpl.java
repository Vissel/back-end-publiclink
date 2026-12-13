package com.qrpublic.apartment.saleenv.impl;

import com.qrpublic.apartment.constant.CommonConstant;
import com.qrpublic.apartment.constant.HeaderConstant;
import com.qrpublic.apartment.constant.LinkConstant;
import com.qrpublic.apartment.core.linkBuilder.LinkBuilder;
import com.qrpublic.apartment.core.model.EnvStateEnum;
import com.qrpublic.apartment.core.model.UserModel;
import com.qrpublic.apartment.core.service.CoreRequestService;
import com.qrpublic.apartment.core.service.CoreTimezoneService;
import com.qrpublic.apartment.core.service.CoreUserService;
import com.qrpublic.apartment.domain.transferinfo.EnvironmentTransferDomain;
import com.qrpublic.apartment.entity.*;
import com.qrpublic.apartment.exception.EnvironmentCreationException;
import com.qrpublic.apartment.exception.ValidationException;
import com.qrpublic.apartment.integration.SecurityCheckClient;
import com.qrpublic.apartment.product.ProductMediaAssetDomain;
import com.qrpublic.apartment.repository.PictureRepository;
import com.qrpublic.apartment.repository.ProductRepository;
import com.qrpublic.apartment.repository.SaleEnvironmentRepository;
import com.qrpublic.apartment.requestmodel.OrderDTO;
import com.qrpublic.apartment.requestmodel.PictureDTO;
import com.qrpublic.apartment.requestmodel.ProductDTO;
import com.qrpublic.apartment.requestmodel.UpdateProductRequest;
import com.qrpublic.apartment.saleenv.SaleSpaceService;
import com.qrpublic.apartment.saleenv.response.GetSaleSpaceResponse;
import com.qrpublic.apartment.service.CallerRoleService;
import com.qrpublic.apartment.service.LinkService;
import com.qrpublic.apartment.template.model.Result;
import com.qrpublic.apartment.template.service.ProcessCallback;
import com.qrpublic.apartment.template.service.PublicLinkServiceTemplate;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.SimpleDateFormat;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Slf4j
@Service
public class SaleSpaceServiceImpl implements SaleSpaceService {

    @Autowired
    PublicLinkServiceTemplate publicLinkServiceTemplate;

    @Autowired
    LinkService linkService;

    @Autowired
    CoreRequestService coreRequestService;

    @Autowired
    CoreUserService coreUserService;

    @Autowired
    SaleEnvironmentRepository saleEnvironmentRepository;

    @Autowired
    ProductRepository productRepository;

    @Autowired
    PictureRepository pictureRepository;

    @Autowired
    ProductMediaAssetDomain productMediaAssetDomain;

    @Autowired
    CoreTimezoneService coreTimezoneService;

    @Autowired
    SecurityCheckClient securityCheckClient;

    @Autowired
    EnvironmentTransferDomain environmentTransferDomain;

    @Autowired
    CallerRoleService callerRoleService;

    @Override
    public Result<GetSaleSpaceResponse> getSaleSpace(String token, Map<String, Object> headers) {
        return getSaleSpace(token, headers, false);
    }

    /**
     * The page only ever holds the slug, so the JWT behind it is resolved here
     * and never stored in the browser address. Everything else - expiry
     * tolerance, seller view, media mode - is the token path unchanged.
     */
    @Override
    public Result<GetSaleSpaceResponse> getSaleSpaceBySlug(String slug, Map<String, Object> headers,
            boolean referenceMedia) {
        return getSaleSpace(tokenForSlug(slug), headers, referenceMedia);
    }

    /** Stored token of a short link, or a 400 when the slug is unknown/empty. */
    private String tokenForSlug(String slug) {
        if (slug == null || slug.isBlank()) {
            throw new ValidationException("Invalid link.");
        }
        SaleEnvironment env = saleEnvironmentRepository.findBySlug(slug.trim())
                .orElseThrow(() -> new ValidationException("Invalid link."));
        if (env.getPublicLink() == null || env.getPublicLink().isBlank()) {
            throw new ValidationException("Invalid link.");
        }
        return env.getPublicLink();
    }

    /**
     * {@code referenceMedia} is the page asking for media URLs instead of media
     * bytes. It changes which query runs, not just what is serialized: the
     * ordinary read has to page every {@code picture.data} LONGTEXT into memory
     * to build its response even if the JSON then leaves the field out, which is
     * the cost this move is meant to take away. Pictures that are still inline
     * (not backfilled yet) keep coming back as {@code data} either way, so a
     * page never shows a broken image.
     */
    @Override
    public Result<GetSaleSpaceResponse> getSaleSpace(String token, Map<String, Object> headers,
            boolean referenceMedia) {
        return publicLinkServiceTemplate.execute(new ProcessCallback<Void, GetSaleSpaceResponse>() {

            @Override
            public Void getRequest() {
                return null;
            }

            @Override
            public void preProcess(Void request) {
                if (!linkService.validateLinkButNotExpiredValidation(token)) {
                    throw new IllegalArgumentException("Invalid token.");
                }
            }

            @Override
            public GetSaleSpaceResponse process() {
                final String loggedInUsername = getHeader(headers, HeaderConstant.USER_ID_HEADER);
                String requestUUID = (String) linkService.extractClaimByKey(token, LinkConstant.CLAIM_SUBJECT);
                Optional<Request> requestOpt = coreRequestService.getRequestByUuid(requestUUID);

                String usernameOfEnv = (String) linkService.extractClaimByKey(token, LinkConstant.PARAM_USERNAME);
                UserModel userModel = findUserByUsername(usernameOfEnv);
                boolean isValidSellerView = checkValidSellerView(userModel, loggedInUsername, headers);

                SaleEnvironment saleEnvironment = requestOpt
                        .flatMap(saleEnvironmentRepository::findFirstByRequestOrderByCreatedAtDesc)
                        .orElseThrow(() -> new EnvironmentCreationException("Environment not found:" + requestUUID));

                String envId = saleEnvironment.getEnvId();
                List<Order> orders = saleEnvironmentRepository.findWithOrdersById(envId)
                        .map(SaleEnvironment::getListOrder)
                        .orElse(Collections.emptyList());

                Long requestId = saleEnvironmentRepository.findWithRequestById(envId)
                        .map(se -> se.getRequest().getReqId())
                        .orElse(null);
                if (requestId == null) {
                    return buildGetSaleSpaceResponse(saleEnvironment, orders, Collections.emptyList(), userModel,
                            isValidSellerView, requestUUID, Collections.emptyMap());
                }

                List<Product> products = referenceMedia
                        ? productRepository.findProductsForMediaReferenceRead(requestId)
                        : productRepository.findProductsWithPicturesByRequestId(requestId);
                Map<Long, List<PictureDTO>> mediaByProduct = referenceMedia
                        ? buildReferenceMedia(requestId)
                        : Collections.emptyMap();

                return buildGetSaleSpaceResponse(saleEnvironment, orders, products, userModel, isValidSellerView,
                        requestUUID, mediaByProduct, referenceMedia);
            }

            private boolean checkValidSellerView(UserModel userModel, String loggedInUsername,
                    Map<String, Object> headers) {
                if (userModel != null) {
                    final String sellerName = userModel.getUsername();
                    if (callerRoleService.isOwnerOrAdmin(loggedInUsername, sellerName)) {
                        String authHeader = getHeader(headers, HeaderConstant.AUTHORIZATION);
                        if (authHeader != null && authHeader.startsWith(HeaderConstant.BEARER_PREFIX)) {
                            String authToken = authHeader.substring(HeaderConstant.BEARER_PREFIX.length());
                            return securityCheckClient.checkToken(authToken).block();
                        }
                    }
                }
                return false;
            }

            private String getHeader(Map<String, Object> headers, String name) {
                if (headers == null || name == null) {
                    return null;
                }
                Object val = headers.get(name);
                if (val != null) {
                    return val.toString();
                }
                String lower = name.toLowerCase();
                for (Map.Entry<String, Object> entry : headers.entrySet()) {
                    if (entry.getKey().toLowerCase().equals(lower)) {
                        return entry.getValue() != null ? entry.getValue().toString() : null;
                    }
                }
                return null;
            }

            private UserModel findUserByUsername(String username) {
                return Stream.of(username).filter(Objects::nonNull)
                        .map(coreUserService::findByUsername)
                        .filter(Objects::nonNull)
                        .findFirst()
                        .orElse(null);
            }
        });
    }

    @Override
    public String getDBTimezone() {
        return coreTimezoneService.getDatabaseTimeZone().getDisplayName();
    }

    /**
     * Gallery metadata for a whole request without touching
     * {@code picture.data}, then the inline bytes of the rows that have
     * no asset yet. Once the backfill has run, that second query has an
     * empty id list and the read costs two small selects.
     */
    private Map<Long, List<PictureDTO>> buildReferenceMedia(Long requestId) {
        List<Object[]> rows = pictureRepository.findMetadataByRequestId(requestId);
        if (rows.isEmpty()) {
            return Collections.emptyMap();
        }
        List<Long> inlineIds = rows.stream()
                .filter(row -> row[4] == null)
                .map(row -> (Long) row[1])
                .toList();
        Map<Long, Picture> stillInline = inlineIds.isEmpty()
                ? Collections.emptyMap()
                : pictureRepository.findAllById(inlineIds).stream()
                        .collect(Collectors.toMap(Picture::getPicId, picture -> picture));

        Map<Long, List<PictureDTO>> byProduct = new LinkedHashMap<>();
        for (Object[] row : rows) {
            Long productId = (Long) row[0];
            String assetId = (String) row[4];
            PictureDTO dto = new PictureDTO(null, (String) row[2], null, (String) row[3]);
            if (assetId != null) {
                dto.setAttachmentId(assetId);
                dto.setUrl(ProductMediaAssetDomain.urlFor(assetId));
            } else {
                Picture picture = stillInline.get((Long) row[1]);
                dto.setData(picture == null ? null : picture.getData());
            }
            byProduct.computeIfAbsent(productId, key -> new ArrayList<>()).add(dto);
        }
        return byProduct;
    }

    private GetSaleSpaceResponse buildGetSaleSpaceResponse(SaleEnvironment saleEnvironment,
            List<Order> orders,
            List<Product> products,
            UserModel userModel,
            boolean isValidSellerView,
            String requestUUID,
            Map<Long, List<PictureDTO>> mediaByProduct) {
        return buildGetSaleSpaceResponse(saleEnvironment, orders, products, userModel, isValidSellerView,
                requestUUID, mediaByProduct, false);
    }

    private GetSaleSpaceResponse buildGetSaleSpaceResponse(SaleEnvironment saleEnvironment,
            List<Order> orders,
            List<Product> products,
            UserModel userModel,
            boolean isValidSellerView,
            String requestUUID,
            Map<Long, List<PictureDTO>> mediaByProduct,
            boolean referenceMedia) {
        GetSaleSpaceResponse response = new GetSaleSpaceResponse();
        response.setReqUuid(requestUUID);
        response.setSellerFullName(userModel == null ? null : userModel.getName());
        response.setSellerUsername(userModel == null ? null : userModel.getUsername());
        if (isValidSellerView) {
            response.setIsSellerView(true);
        }

        response.setPublicLink(shortPublicLink(saleEnvironment));
        // The page needs the minted token for the order/booking writes that
        // still take it; handing it back in the JSON body keeps it out of the
        // URL while granting exactly the capability the link holder already has.
        response.setLinkToken(saleEnvironment.getPublicLink());
        response.setEnvState(saleEnvironment.isState() ? EnvStateEnum.ACTIVE.name() : EnvStateEnum.INACTIVE.name());
        if (saleEnvironment.getCreatedAt() != null) {
            response.setCreatedAt(saleEnvironment.getCreatedAt().toString());
        }
        if (saleEnvironment.getEndedAt() != null) {
            response.setEndedAt(saleEnvironment.getEndedAt().toString());
        }
        response.setPlannedEndedAt(saleEnvironment.getWillEndedAt() != null
                ? saleEnvironment.getWillEndedAt().toString()
                : null);
        response.setPlannedStartedAt(saleEnvironment.getWillStartedAt() != null
                ? saleEnvironment.getWillStartedAt().toString()
                : null);
        response.setNotStartedYet(saleEnvironment.getWillStartedAt() != null && saleEnvironment.getWillStartedAt()
                .after(new java.sql.Timestamp(coreTimezoneService.getNow().getTime())));
        // The order list is only returned to the seller/admin so a buyer
        // cannot read other buyers' names/notes off a public link. The
        // frontend's OrdersManageTable already gates rendering on canManageOrders,
        // and availableAmount is computed server-side from the orders list
        // independently of this field. Personal purchase history goes through
        // the new /api/v1/bookings/history endpoint.
        if (isValidSellerView) {
            response.setListOrder(toOrderDTOs(orders, shortPublicLink(saleEnvironment)));
        }
        response.setListProduct(toProductDTOs(products, mediaByProduct, referenceMedia));
        response.setAvailableAmount(calculateAvailableAmount(products, orders));
        response.setProductType(products.isEmpty() || products.get(0).getProductType() == null
                ? "STANDARD"
                : products.get(0).getProductType());
        response.setTransferInfo(environmentTransferDomain.resolve(saleEnvironment));
        return response;
    }

    /**
     * Shareable address of an environment: the short slug link when the row
     * has one (everything minted since changeset 053), otherwise the legacy
     * token URL so pre-backfill rows keep a working page.
     */
    private String shortPublicLink(SaleEnvironment env) {
        return env.getSlug() != null && !env.getSlug().isBlank()
                ? LinkBuilder.buildShortLink(env.getSlug())
                : LinkBuilder.buildPublicLink(env.getPublicLink());
    }

    private int calculateAvailableAmount(List<Product> products, List<Order> orders) {
        // A request with no product rows reaches this point (requestId null or an
        // empty product list); getFirst() used to throw NoSuchElementException and
        // surface as an empty-bodied 500 on the public link.
        if (products == null || products.isEmpty()) {
            return 0;
        }
        int orderedAmount = orders.stream().mapToInt(Order::getAmount).sum();
        return products.getFirst().getTotal_amount() - orderedAmount;
    }

    private List<OrderDTO> toOrderDTOs(List<Order> orders, String publicLink) {
        if (orders == null || orders.isEmpty()) {
            return Collections.emptyList();
        }
        SimpleDateFormat formatter = new SimpleDateFormat(CommonConstant.DATETIME_PATTERN);
        formatter.setTimeZone(TimeZone.getTimeZone("UTC"));
        List<OrderDTO> result = new ArrayList<>();
        for (Order o : orders) {
            String orderedTime = o.getOrderedAt() != null
                    ? formatter.format(new Date(o.getOrderedAt().getTime()))
                    : null;
            result.add(new OrderDTO(o.getOrderId(), orderedTime, o.getBuyerName(), publicLink,
                    o.isDelivered(), o.isGetMoney(), o.getSellerNote(), o.getAmount(), o.getUnit(), o.getNote()));
        }
        return result;
    }

    @Override
    @Transactional
    public boolean updateProduct(UpdateProductRequest req) {
        if (!linkService.validateLink(req.getToken())) {
            throw new IllegalArgumentException("Invalid or expired token.");
        }
        Optional<Product> opt = productRepository.findByIdWithPicMaps(req.getProductId());
        if (opt.isEmpty()) {
            throw new IllegalArgumentException("Product not found: " + req.getProductId());
        }
        Product product = opt.get();
        product.setProductName(req.getProductName());
        if (req.getDescription() != null) {
            product.setDescription(req.getDescription());
        }
        product.setAmount(req.getAmount());
        product.setUnit(req.getUnit());
        product.setPrice(req.getPrice());
        // The edit dialog's stock field edits the total the seller can sell
        // and sends the sold quantity (amount) back unchanged; the order path
        // recomputes amount from the orders that actually exist.
        if (req.getTotalAmount() > 0) {
            product.setTotal_amount(req.getTotalAmount());
        }

        // Keep Hibernate's managed collection and mutate it in place. Replacing
        // the orphanRemoval collection fails at commit with a dereferenced collection.
        if (req.getListPicProMap() != null) {
            // Resolved first, and only then applied: an invalid gallery must not
            // leave the product with half its pictures deleted. Each item is
            // either an uploaded reference (its bytes already on disk, so a
            // re-saved picture costs a few characters) or legacy inline base64.
            List<ProductMediaAssetDomain.PictureDraft> attachments = productMediaAssetDomain
                    .toPictureDrafts(req.getListPicProMap().stream()
                            .map(pic -> new ProductMediaAssetDomain.PictureSpec(pic.getTitle(), pic.getData(),
                                    pic.getMediaType(), pic.getAttachmentId()))
                            .toList(),
                            product.getRequest());

            List<ProductPictureMap> picMaps = product.getListPicProMap();
            if (picMaps == null) {
                picMaps = new ArrayList<>();
                product.setListPicProMap(picMaps);
            }
            picMaps.clear();
            for (ProductMediaAssetDomain.PictureDraft attachment : attachments) {
                Picture picture = new Picture();
                picture.setTitle(attachment.title());
                picture.setData(attachment.data());
                picture.setAssetId(attachment.assetId());
                picture.setMediaType(attachment.mediaType());
                picMaps.add(new ProductPictureMap(product, picture));
            }
        }

        productRepository.save(product);
        log.info("Updated product '{}' (id={}) for token={}",
                product.getProductName(), product.getProductId(), req.getToken());
        return true;
    }

    private List<ProductDTO> toProductDTOs(List<Product> products, Map<Long, List<PictureDTO>> mediaByProduct,
            boolean referenceMedia) {
        if (products == null || products.isEmpty()) {
            return Collections.emptyList();
        }
        Map<Long, List<PictureDTO>> media = mediaByProduct == null
                ? Collections.emptyMap()
                : mediaByProduct;
        List<ProductDTO> result = new ArrayList<>();
        for (Product p : products) {
            // A reference-mode read must NEVER fall back to the entity collection:
            // those products were fetched without it (findProductsForMediaReferenceRead
            // leaves listPicProMap lazy) and this method runs with no open session, so
            // touching it throws LazyInitializationException - which reached the public
            // page as an empty-bodied 500 whenever a request had no media rows at all.
            // An empty gallery is the correct answer in that case. Every other caller
            // still reads the entities, which is what inlinePicturesOf does.
            List<PictureDTO> pictures = referenceMedia
                    ? media.getOrDefault(p.getProductId(), Collections.emptyList())
                    : inlinePicturesOf(p);
            ProductDTO dto = new ProductDTO(p.getProductName(), p.getAmount(), p.getUnit(),
                    p.getPrice(), p.getTotal_amount(), pictures);
            dto.setProductId(p.getProductId());
            dto.setDescription(p.getDescription());
            result.add(dto);
        }
        return result;
    }

    private List<PictureDTO> inlinePicturesOf(Product p) {
        if (p.getListPicProMap() == null) {
            return Collections.emptyList();
        }
        return p.getListPicProMap().stream()
                .filter(map -> map.getPicture() != null)
                .map(map -> ProductMediaAssetDomain.toDTO(map.getPicture()))
                .toList();
    }
}
