package com.qrpublic.apartment.controller;

import com.qrpublic.apartment.constant.HeaderConstant;
import com.qrpublic.apartment.core.model.EnvStateEnum;
import com.qrpublic.apartment.exception.ResourceNotFoundException;
import com.qrpublic.apartment.order.OrderService;
import com.qrpublic.apartment.paymentplan.request.PaymentConfirmRequest;
import com.qrpublic.apartment.paymentplan.request.PaymentInfoRequest;
import com.qrpublic.apartment.paymentplan.response.PaymentConfirmResponse;
import com.qrpublic.apartment.paymentplan.response.PaymentInfoResponse;
import com.qrpublic.apartment.paymentplan.response.PlanCatalogResponse;
import com.qrpublic.apartment.service.PaymentPlanPublicService;
import com.qrpublic.apartment.service.SelfRegisterService;
import com.qrpublic.apartment.service.SelfServicePlanService;
import com.qrpublic.apartment.requestmodel.SaleEnvDTO;
import com.qrpublic.apartment.saleenv.SaleEnvironmentService;
import com.qrpublic.apartment.saleenv.SaleSpaceService;
import com.qrpublic.apartment.saleenv.request.AddOrderRequest;
import com.qrpublic.apartment.saleenv.response.GetSaleSpaceResponse;
import com.qrpublic.apartment.saleenv.response.LinkRedirectResponse;
import com.qrpublic.apartment.saleenv.response.SaleUrlResponse;
import com.qrpublic.apartment.service.LinkService;
import com.qrpublic.apartment.service.RedirectionService;
import com.qrpublic.apartment.template.ResponseEntityConvertor;
import com.qrpublic.apartment.user.PubUserService;
import com.qrpublic.apartment.user.request.SellerRegisterRequest;
import com.qrpublic.apartment.user.request.SelfRegisterRequest;
import com.qrpublic.apartment.user.response.SellerRegisterResponse;
import com.qrpublic.apartment.user.response.SelfRegisterResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/api/v1/publish")
public class PageController {

    /** Query value of {@code mediaMode} that switches the gallery to URLs. */
    private static final String MEDIA_MODE_REFERENCE = "reference";

    @Autowired
    private LinkService linkService;
    @Autowired
    private SaleEnvironmentService envService;
    @Autowired
    private OrderService orderService;
    @Autowired
    private RedirectionService redirectionService;
    @Autowired
    SaleSpaceService saleSpaceService;

    @Autowired
    PubUserService pubUserService;

    @Autowired
    PaymentPlanPublicService paymentPlanPublicService;

    @Autowired
    SelfRegisterService selfRegisterService;

    @Autowired
    SelfServicePlanService selfServicePlanService;

    @GetMapping("/testGet")
    public Mono<ResponseEntity<String>> index() {
        return Mono.just(ResponseEntity.ok("Home response"));
    }

    @GetMapping("/getTimeZone")
    public Mono<String> getTimeZone() {
        return Mono.just("Timezone is: " + saleSpaceService.getDBTimezone());
    }

    /**
     * Determine the direction of seller. Returns JSON with destination path:
     * - /api/v1/publish/saleUrl if the link is valid and not expired, username
     * exists and seller has valid JWT token.
     * - /login if the seller has invalid or missing JWT token.
     * - /api/v1/publish/register if the link is valid and not expired, username
     * does not exist.
     * Returns INVALID status if the link token is invalid or expired.
     */
    @GetMapping("/link")
    public Mono<ResponseEntity<LinkRedirectResponse>> handleSecureLink(
            @RequestParam String reqUuid, @RequestParam String token,
            @RequestHeader Map<String, String> headers) {
        return Mono.fromCallable(() -> redirectionService.resolveDestination(reqUuid, token, headers))
                .subscribeOn(Schedulers.boundedElastic())
                .map(destination -> {
                    if (destination == null) {
                        return ResponseEntity.badRequest().body(
                                LinkRedirectResponse.builder()
                                        .status("INVALID")
                                        .destination(null)
                                        .build());
                    }
                    return ResponseEntity.ok(
                            LinkRedirectResponse.builder()
                                    .status("REDIRECT")
                                    .destination(destination)
                                    .build());
                });
    }

    @GetMapping("/getSaleUrl")
    public Mono<SaleUrlResponse> getSaleUrl(@RequestParam String requestUuid) {
        return Mono.fromCallable(() -> {
            SaleEnvDTO dto = envService.getSaleEnvironmentByRequestUuid(requestUuid);
            return SaleUrlResponse.builder()
                    .sellerName(dto.getSellerName())
                    .publicLink(dto.getPublicLink())
                    .envState(dto.isEnvStatus() ? EnvStateEnum.ACTIVE.name() : EnvStateEnum.INACTIVE.name())
                    .build();
        })
                .subscribeOn(Schedulers.boundedElastic())
                .onErrorResume(ResourceNotFoundException.class, e -> Mono.empty());
    }

    /**
     * The public sale page. Callers hold either the short-link slug or, on
     * links shared before the slug existed, the raw token.
     *
     * @param mediaMode {@code reference} returns the gallery as media URLs and
     *                  skips loading the stored bytes; the default returns the
     *                  inline base64 older clients still expect.
     */
    @PostMapping("/publink")
    public Mono<ResponseEntity<GetSaleSpaceResponse>> accessPublicLink(
            @RequestParam(required = false) String token,
            @RequestParam(required = false) String slug,
            @RequestParam(value = "mediaMode", required = false) String mediaMode,
            @RequestHeader Map<String, Object> headers) {
        boolean referenceMedia = MEDIA_MODE_REFERENCE.equalsIgnoreCase(mediaMode);
        return Mono.fromCallable(() -> {
            if (slug != null && !slug.isBlank()) {
                return saleSpaceService.getSaleSpaceBySlug(slug, headers, referenceMedia);
            }
            if (token == null || token.isBlank()) {
                throw new com.qrpublic.apartment.exception.ValidationException("Missing token or slug.");
            }
            return saleSpaceService.getSaleSpace(token, headers, referenceMedia);
        })
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
    }

    @PostMapping("/order")
    public Mono<ResponseEntity<Object>> addOrder(
            @RequestBody AddOrderRequest request,
            @RequestHeader(value = HeaderConstant.USER_ID_HEADER, defaultValue = "") String callerUsername) {
        return Mono.fromCallable(() -> orderService.addOrder(request, callerUsername))
                .subscribeOn(Schedulers.boundedElastic())
                .map(result -> {
                    if (result.isSuccess()) {
                        return ResponseEntity.ok(result.getData());
                    }
                    // A failed Result still carried HTTP 200 and the buyer saw
                    // success while no order existed; surface the refusal as a
                    // real status with the message the service recorded.
                    return ResponseEntity.status(result.getErrorCode())
                            .body(result.getErrorMessage());
                });
    }

    /**
     * when seller redirect to register page and do register.
     *
     * @param request
     * @return
     */
    @PostMapping("/register")
    Mono<ResponseEntity<SellerRegisterResponse>> register(@RequestBody SellerRegisterRequest request) {
        return pubUserService.registerNewSeller(request);
    }

    /**
     * Open self-registration: a visitor creates their own seller account
     * without an admin invitation. 200 created, 409 username taken, 400 bad
     * input, 503 the account service could not be reached.
     */
    @PostMapping("/self-register")
    Mono<ResponseEntity<SelfRegisterResponse>> selfRegister(@RequestBody SelfRegisterRequest request) {
        return selfRegisterService.selfRegister(request);
    }

    /**
     * Plans on sale, public so the register screen can show what a seller
     * gets for their money before asking for an email address.
     *
     * @param group PRODUCT or BOOKING to see only that purpose group; blank
     *              returns the whole catalog, which is what the register
     *              preview of both price lists needs
     */
    @GetMapping("/plans")
    public Mono<ResponseEntity<PlanCatalogResponse>> plans(
            @RequestParam(value = "group", required = false) String group) {
        return Mono.fromCallable(() -> selfServicePlanService.publicCatalog(group))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
    }

    /**
     * Public payment page data. The payment URL token is the only credential,
     * no authorization here.
     */
    @PostMapping("/payment/info")
    public Mono<ResponseEntity<PaymentInfoResponse>> paymentInfo(@RequestBody PaymentInfoRequest request) {
        return Mono.fromCallable(() -> paymentPlanPublicService.paymentInfo(request.getToken()))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
    }

    /**
     * Seller confirms the bank transfer; admins get a notification.
     */
    @PostMapping("/payment/confirm")
    public Mono<ResponseEntity<PaymentConfirmResponse>> confirmPayment(
            @RequestBody PaymentConfirmRequest request) {
        return Mono.fromCallable(() -> paymentPlanPublicService.confirmPayment(request))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
    }

}
