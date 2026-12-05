package com.qrpublic.apartment.controller;

import com.qrpublic.apartment.model.SellerDTO;
import com.qrpublic.apartment.constant.HeaderConstant;
import com.qrpublic.apartment.domain.product.ProductTitleDomain;
import com.qrpublic.apartment.domain.environment.EnvironmentTimeAdminDomain;
import com.qrpublic.apartment.domain.transferinfo.EnvironmentTransferDomain;
import com.qrpublic.apartment.model.notification.SellerEnvironmentListResponse;
import com.qrpublic.apartment.model.notification.SellerListResponse;
import com.qrpublic.apartment.paymentplan.request.CreateSellerPlanRequest;
import com.qrpublic.apartment.paymentplan.response.CreateSellerPlanResponse;
import com.qrpublic.apartment.requestmodel.Pagination;
import com.qrpublic.apartment.requestmodel.RequestDTO;
import com.qrpublic.apartment.requestmodel.SaleEnvDTO;
import com.qrpublic.apartment.requestmodel.SendNotificationRequest;
import com.qrpublic.apartment.saleenv.SaleEnvironmentService;
import com.qrpublic.apartment.saleenv.SellerService;
import com.qrpublic.apartment.saleenv.request.ActivateEnvironmentRequest;
import com.qrpublic.apartment.saleenv.request.DeactivateEnvironmentRequest;
import com.qrpublic.apartment.saleenv.request.ExtendEnvironmentRequest;
import com.qrpublic.apartment.saleenv.request.ListEnvironmentRequest;
import com.qrpublic.apartment.saleenv.request.UpdateEnvironmentTransferRequest;
import com.qrpublic.apartment.saleenv.request.UpdateEnvironmentWindowRequest;
import com.qrpublic.apartment.saleenv.request.UpdateProductTitleRequest;
import com.qrpublic.apartment.saleenv.response.EnvTransferInfoDTO;
import com.qrpublic.apartment.saleenv.response.ListEnvironmentResponse;
import com.qrpublic.apartment.saleenv.response.ProductTitleResponse;
import com.qrpublic.apartment.service.AdminService;
import com.qrpublic.apartment.service.AdminUserService;
import com.qrpublic.apartment.service.AdminUserManageService;
import com.qrpublic.apartment.service.NotificationService;
import com.qrpublic.apartment.service.PaymentPlanAdminService;
import com.qrpublic.apartment.service.RequestService;
import com.qrpublic.apartment.service.YogaAdminService;
import com.qrpublic.apartment.template.ResponseEntityConvertor;
import com.qrpublic.apartment.template.model.Result;
import com.qrpublic.apartment.user.request.AdminAccountListRequest;
import com.qrpublic.apartment.user.request.AdminAccountRemoveRequest;
import com.qrpublic.apartment.user.request.AdminAccountStatusRequest;
import com.qrpublic.apartment.user.request.AdminAccountUpdateRequest;
import com.qrpublic.apartment.user.request.AdminCreateUserRequest;
import com.qrpublic.apartment.user.request.AdminRoleRequest;
import com.qrpublic.apartment.user.request.ListUserRequest;
import com.qrpublic.apartment.user.response.AdminAccountListResponse;
import com.qrpublic.apartment.user.response.AdminAccountRemoveResponse;
import com.qrpublic.apartment.user.response.AdminAccountResponse;
import com.qrpublic.apartment.user.response.AdminCreateUserResponse;
import com.qrpublic.apartment.user.response.ListUserResponse;
import com.qrpublic.apartment.yoga.request.ResetPasswordRequest;
import com.qrpublic.apartment.yoga.response.ResetPasswordResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/admin/v1")
public class AdminController {
        @Autowired
        RequestService requestService;

        @Autowired
        SaleEnvironmentService envService;

        @Autowired
        AdminService adminService;

        @Autowired
        NotificationService notificationService;

        @Autowired
        PaymentPlanAdminService paymentPlanAdminService;

        @Autowired
        YogaAdminService yogaAdminService;

        @Autowired
        AdminUserService adminUserService;

        @Autowired
        AdminUserManageService adminUserManageService;

        @Autowired
        EnvironmentTransferDomain environmentTransferDomain;

        @Autowired
        ProductTitleDomain productTitleDomain;

        @Autowired
        SellerService sellerService;

        @Autowired
        EnvironmentTimeAdminDomain environmentTimeAdminDomain;

        /**
         * Display environment list for administrator to manage, including the link
         * generation
         * TODO
         *
         * @return
         */
        @PostMapping("/getEnvironments")
        public Mono<ResponseEntity<ListEnvironmentResponse>> getEnvironments(
                        @RequestBody Pagination<ListEnvironmentRequest> request) {
                return adminService.getSaleEnvironment(request)
                                .map(ResponseEntity::ok)
                                .defaultIfEmpty(ResponseEntity.status(HttpStatus.NO_CONTENT).build());
        }

        /**
         * Admin rename of any product, regardless of product type. The gateway
         * restricts /admin/v1/** to admin roles; the header identifies the caller
         * for the audit log.
         */
        @PostMapping("/product/title")
        public Mono<ResponseEntity<ProductTitleResponse>> updateProductTitle(
                        @Valid @RequestBody UpdateProductTitleRequest request,
                        @RequestHeader(value = HeaderConstant.USER_ID_HEADER, defaultValue = "") String adminUsername) {
                return Mono.fromCallable(() -> ResponseEntity.ok(productTitleDomain.updateForAdmin(
                                request.getProductId(), request.getTitle(), adminUsername)))
                                .subscribeOn(Schedulers.boundedElastic());
        }

        /**
         * Administrator create request, product and response access generation page Not
         * used
         */
        @PostMapping("/generationPage")
        // @PreAuthorize(value = "hasRole('Admin')")
        public ResponseEntity<RequestDTO> getGenerationPage(@RequestBody SellerDTO sellerDTO) {
                // create request
                RequestDTO requestDTO = requestService.createTempRequestDTO(sellerDTO);

                // response, UI navigate to the link generation page
                return ResponseEntity.ok(requestDTO);
        }

        @PostMapping("/listUser")
        public Mono<ResponseEntity<ListUserResponse>> getListUser(@RequestBody Pagination<ListUserRequest> request) {
                return adminService.listInnerUsers(request)
                                .map(ResponseEntity::ok)
                                .defaultIfEmpty(ResponseEntity.status(HttpStatus.NO_CONTENT).build());
        }

        /**
         * Get detailed environment info including pricing records for a given request
         * UUID.
         */
        @GetMapping("/getEnvironmentDetail")
        public Mono<ResponseEntity<SaleEnvDTO>> getEnvironmentDetail(@RequestParam String requestUuid) {
                return envService.getEnvironmentDetailByRequestUuid(requestUuid)
                                .map(ResponseEntity::ok)
                                .defaultIfEmpty(ResponseEntity.notFound().build());
        }

        /**
         * Send notification to sellers.
         */
        @PostMapping("/notify/send")
        public Mono<ResponseEntity<Void>> sendNotification(
                        @RequestBody SendNotificationRequest request,
                        @RequestHeader(value = "X-User-ID", defaultValue = "admin") String adminUsername) {
                return ResponseEntityConvertor.convertToMonoResponseEntity(
                                notificationService.sendNotification(request, adminUsername));
        }

        /**
         * Get paginated list of sellers with environment counts (for notification
         * compose UI).
         */
        @GetMapping("/notify/sellers")
        public Mono<ResponseEntity<SellerListResponse>> getSellers(
                        @RequestParam(required = false) String search,
                        @RequestParam(defaultValue = "0") int page,
                        @RequestParam(defaultValue = "20") int size) {
                return ResponseEntityConvertor.convertToMonoResponseEntity(
                                notificationService.getSellers(search, page, size));
        }

        /**
         * Get environments for a specific seller (on-demand loading).
         */
        @GetMapping("/notify/sellers/{username}/environments")
        public Mono<ResponseEntity<SellerEnvironmentListResponse>> getSellerEnvironments(
                        @PathVariable String username) {
                return ResponseEntityConvertor.convertToMonoResponseEntity(
                                notificationService.getSellerEnvironments(username));
        }

        /**
         * Extend the seller authentication link by generating a new token with +15
         * minutes expiry.
         */
        @PostMapping("/extendAuthLink")
        public Mono<ResponseEntity<SaleEnvDTO>> extendAuthLink(@RequestBody Map<String, String> body) {
                String requestUuid = body.get("requestUuid");
                return envService.extendAuthLink(requestUuid)
                                .map(ResponseEntity::ok)
                                .defaultIfEmpty(ResponseEntity.notFound().build());
        }

        /**
         * Admin shows one of the admin's own transfer accounts on a seller's sale
         * page, or hides it again (blank transferCode). Same seller feature, admin
         * side; the body is empty after a detach.
         */
        @PostMapping("/environment/transferInfo")
        public Mono<ResponseEntity<EnvTransferInfoDTO>> updateEnvironmentTransferInfo(
                        @Valid @RequestBody UpdateEnvironmentTransferRequest request,
                        @RequestHeader(value = HeaderConstant.USER_ID_HEADER, defaultValue = "") String adminUsername) {
                return Mono.fromCallable(() -> ResponseEntity.ok(environmentTransferDomain.updateForAdmin(
                                request.getRequestUuid(), request.getTransferCode(), adminUsername)))
                                .subscribeOn(Schedulers.boundedElastic());
        }

        /**
         * Admin edit of the sale window (move the closing time, close now, or
         * extend within the paid plan). Same seller feature, admin side: the
         * gateway already restricts this namespace to the admin role, so the
         * service skips the seller-ownership comparison.
         */
        @PostMapping("/environment/updateWindow")
        public Mono<ResponseEntity<SaleEnvDTO>> updateEnvironmentWindow(
                        @RequestBody UpdateEnvironmentWindowRequest request) {
                return Mono
                                .fromCallable(() -> ResponseEntity
                                                .ok(sellerService.updateEnvironmentWindowForAdmin(request)))
                                .subscribeOn(Schedulers.boundedElastic());
        }

        /**
         * Admin brings a closed product link back to life: a new activation instant
         * plus how many hours it stays open, charged to a plan of the seller. The
         * window has to fit inside that plan's payment deadline, which is never
         * moved here, and the response carries the freshly minted public link.
         */
        @PostMapping("/environment/activate")
        public Mono<ResponseEntity<SaleEnvDTO>> activateEnvironment(
                        @RequestBody ActivateEnvironmentRequest request) {
                return Mono.fromCallable(() -> ResponseEntity.ok(environmentTimeAdminDomain.activate(request)))
                                .subscribeOn(Schedulers.boundedElastic());
        }

        /**
         * Admin deactivation of a running link: closed now when no future instant is
         * sent (the plan slot returns), otherwise the planned end moves and the
         * scheduler closes it at that time.
         */
        @PostMapping("/environment/deactivate")
        public Mono<ResponseEntity<SaleEnvDTO>> deactivateEnvironment(
                        @RequestBody DeactivateEnvironmentRequest request) {
                return Mono.fromCallable(() -> ResponseEntity.ok(environmentTimeAdminDomain.deactivate(request)))
                                .subscribeOn(Schedulers.boundedElastic());
        }

        /**
         * Admin extension of a running link, bounded by the payment deadline of the
         * plan it is charged to. Selecting a different plan moves the link, and the
         * environment must be linked to a plan either way.
         */
        @PostMapping("/environment/extend")
        public Mono<ResponseEntity<SaleEnvDTO>> extendEnvironment(
                        @RequestBody ExtendEnvironmentRequest request) {
                return Mono.fromCallable(() -> ResponseEntity.ok(environmentTimeAdminDomain.extend(request)))
                                .subscribeOn(Schedulers.boundedElastic());
        }

        /**
         * Assign a payment plan to a seller and get back the payment URL that the
         * admin sends to the seller manually. Repurposed from the old pricing-plan
         * flow: it now creates a payment record (CREATE) plus a payment_plan_user
         * assignment.
         */
        @PostMapping("/createSellerPlan")
        public Mono<ResponseEntity<CreateSellerPlanResponse>> createSellerPlan(
                        @Valid @RequestBody CreateSellerPlanRequest request,
                        @RequestHeader(value = HeaderConstant.USER_ID_HEADER, defaultValue = "admin") String adminUsername) {
                return Mono.fromCallable(() -> paymentPlanAdminService.createSellerPlan(request, adminUsername))
                                .subscribeOn(Schedulers.boundedElastic())
                                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
        }

        /**
         * Admin trigger reset-password from the User List, for any username
         * (buyer or seller). Invalidates the current password and returns a
         * fresh single-use setup link to forward.
         */
        @PostMapping("/user/resetPassword")
        public Mono<ResponseEntity<ResetPasswordResponse>> resetPassword(
                        @RequestBody ResetPasswordRequest request,
                        @RequestHeader(value = HeaderConstant.USER_ID_HEADER, defaultValue = "admin") String adminUsername) {
                return Mono.fromCallable(() -> yogaAdminService.resetPassword(request, adminUsername))
                                .subscribeOn(Schedulers.boundedElastic())
                                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
        }

        /**
         * Admin creates a seller or buyer account from the User List. The
         * account service generates a password that is never returned; the
         * response carries the single-use setup link for the admin to forward
         * (and it is emailed too when an address was given).
         */
        @PostMapping("/user/create")
        public Mono<ResponseEntity<AdminCreateUserResponse>> createUser(
                        @RequestBody AdminCreateUserRequest request,
                        @RequestHeader(value = HeaderConstant.USER_ID_HEADER, defaultValue = "admin") String adminUsername) {
                return Mono.fromCallable(() -> adminUserService.createUser(request, adminUsername))
                                .subscribeOn(Schedulers.boundedElastic())
                                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
        }

        // ------------------------------------------------------- user management
        //
        // The account console. Everything here inherits the gateway's rule on
        // /publiclink/admin/v1/**, so only an admin token reaches it; the acting
        // admin is forwarded to the account service as the actor of every mutation,
        // which is what lets that service refuse an admin editing themselves.
        //
        // These answers keep the Result envelope instead of a bare payload because a
        // refusal here has a reason the admin must read - "last active
        // administrator", "this is the account's only role" - and the bare-payload
        // converter drops the message, leaving only a status code.

        /** Role names the admin may grant, straight from the shared registry. */
        @GetMapping("/userManage/roles")
        public Mono<ResponseEntity<Result<List<String>>>> manageableRoles() {
                return Mono.fromCallable(adminUserManageService::grantableRoles)
                                .subscribeOn(Schedulers.boundedElastic())
                                .map(this::respond);
        }

        /** One page of accounts with their complete role sets and business details. */
        @PostMapping("/userManage/list")
        public Mono<ResponseEntity<Result<AdminAccountListResponse>>> listAccounts(
                        @RequestBody Pagination<AdminAccountListRequest> request,
                        @RequestHeader(value = HeaderConstant.USER_ID_HEADER, defaultValue = "") String adminUsername) {
                return Mono.fromCallable(() -> adminUserManageService.listAccounts(request, adminUsername))
                                .subscribeOn(Schedulers.boundedElastic())
                                .map(this::respond);
        }

        /**
         * Grant one role to an account, leaving its other roles untouched. Adding
         * WRITER to a seller is exactly this call, and it cannot cost them SELLER.
         */
        @PostMapping("/userManage/roles/add")
        public Mono<ResponseEntity<Result<AdminAccountResponse>>> addAccountRole(
                        @RequestBody AdminRoleRequest request,
                        @RequestHeader(value = HeaderConstant.USER_ID_HEADER, defaultValue = "") String adminUsername) {
                return Mono.fromCallable(() -> adminUserManageService.addRole(request, adminUsername))
                                .subscribeOn(Schedulers.boundedElastic())
                                .map(this::respond);
        }

        /** Revoke one role, leaving every other grant in place. */
        @PostMapping("/userManage/roles/revoke")
        public Mono<ResponseEntity<Result<AdminAccountResponse>>> revokeAccountRole(
                        @RequestBody AdminRoleRequest request,
                        @RequestHeader(value = HeaderConstant.USER_ID_HEADER, defaultValue = "") String adminUsername) {
                return Mono.fromCallable(() -> adminUserManageService.revokeRole(request, adminUsername))
                                .subscribeOn(Schedulers.boundedElastic())
                                .map(this::respond);
        }

        /**
         * Activate or deactivate. A deactivated account stops being able to sign in.
         */
        @PostMapping("/userManage/status")
        public Mono<ResponseEntity<Result<AdminAccountResponse>>> setAccountStatus(
                        @RequestBody AdminAccountStatusRequest request,
                        @RequestHeader(value = HeaderConstant.USER_ID_HEADER, defaultValue = "") String adminUsername) {
                return Mono.fromCallable(() -> adminUserManageService.setStatus(request, adminUsername))
                                .subscribeOn(Schedulers.boundedElastic())
                                .map(this::respond);
        }

        /**
         * Edit an account's display name and email. Roles and status are separate
         * calls.
         */
        @PostMapping("/userManage/update")
        public Mono<ResponseEntity<Result<AdminAccountResponse>>> updateAccount(
                        @RequestBody AdminAccountUpdateRequest request,
                        @RequestHeader(value = HeaderConstant.USER_ID_HEADER, defaultValue = "") String adminUsername) {
                return Mono.fromCallable(() -> adminUserManageService.updateAccount(request, adminUsername))
                                .subscribeOn(Schedulers.boundedElastic())
                                .map(this::respond);
        }

        /**
         * Remove the sign-in identity. Business records stay, so sale history
         * remains explainable; the response says whether a business row survives.
         */
        @PostMapping("/userManage/remove")
        public Mono<ResponseEntity<Result<AdminAccountRemoveResponse>>> removeAccount(
                        @RequestBody AdminAccountRemoveRequest request,
                        @RequestHeader(value = HeaderConstant.USER_ID_HEADER, defaultValue = "") String adminUsername) {
                return Mono.fromCallable(() -> adminUserManageService.removeAccount(request, adminUsername))
                                .subscribeOn(Schedulers.boundedElastic())
                                .map(this::respond);
        }

        /**
         * Success is the envelope with its payload; a refusal keeps its own status so
         * the dialog can branch on 403/409 while still showing the reason.
         */
        private <T> ResponseEntity<Result<T>> respond(Result<T> result) {
                if (result.isSuccess()) {
                        return ResponseEntity.ok(result);
                }
                int status = result.getErrorCode() > 0 ? result.getErrorCode() : 500;
                return ResponseEntity.status(status).body(result);
        }
}
