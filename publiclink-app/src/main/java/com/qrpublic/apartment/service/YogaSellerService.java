package com.qrpublic.apartment.service;

import com.qrpublic.apartment.core.model.YogaBookingModel;
import com.qrpublic.apartment.core.model.YogaClassCopyModel;
import com.qrpublic.apartment.core.model.YogaClassModel;
import com.qrpublic.apartment.core.model.SellerPlanModel;
import com.qrpublic.apartment.core.model.YogaEnvModel;
import com.qrpublic.apartment.core.service.CoreYogaEnvironmentService;
import com.qrpublic.apartment.domain.buyerplan.SellerPaymentPlanDomain;
import com.qrpublic.apartment.domain.yoga.YogaBookingDomain;
import com.qrpublic.apartment.domain.yoga.YogaClassDomain;
import com.qrpublic.apartment.domain.yoga.YogaEnvAccess;
import com.qrpublic.apartment.template.model.Result;
import com.qrpublic.apartment.template.service.ProcessCallback;
import com.qrpublic.apartment.template.service.PublicLinkServiceTemplate;
import com.qrpublic.apartment.yoga.request.SellerPlanUpsertRequest;
import com.qrpublic.apartment.yoga.response.SellerPlanAccountSearchResponse;
import com.qrpublic.apartment.yoga.request.YogaBookingPaymentRequest;
import com.qrpublic.apartment.yoga.request.YogaBookingToggleRequest;
import com.qrpublic.apartment.yoga.request.YogaClassCopyRequest;
import com.qrpublic.apartment.yoga.request.YogaClassUpsertRequest;
import com.qrpublic.apartment.yoga.request.YogaRangeRequest;
import com.qrpublic.apartment.yoga.response.YogaResultResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.Assert;

import java.time.LocalDate;
import java.util.List;

/**
 * Seller-facing yoga management. The caller is always taken from the
 * gateway-forwarded header; the domain asserts environment ownership, so a
 * seller can never edit another seller's page.
 */
@Slf4j
@Service
public class YogaSellerService {

    @Autowired
    private PublicLinkServiceTemplate publicLinkServiceTemplate;

    @Autowired
    private YogaClassDomain yogaClassDomain;

    @Autowired
    private YogaBookingDomain yogaBookingDomain;

    @Autowired
    private YogaEnvAccess yogaEnvAccess;

    @Autowired
    private SellerPaymentPlanDomain sellerPaymentPlanDomain;

    @Autowired
    private CoreYogaEnvironmentService coreYogaEnvironmentService;

    public Result<List<YogaClassModel>> listClasses(String token, String sellerUsername) {
        return publicLinkServiceTemplate.execute(new ProcessCallback<String, List<YogaClassModel>>() {
            @Override
            public String getRequest() {
                return token;
            }

            @Override
            public void preProcess(String req) {
                Assert.hasText(req, "Link token is required.");
                Assert.hasText(sellerUsername, "Seller identity is required.");
            }

            @Override
            public List<YogaClassModel> process() {
                return yogaClassDomain.listClasses(token, sellerUsername);
            }
        });
    }

    public Result<YogaResultResponse<YogaClassModel>> upsertClass(YogaClassUpsertRequest request,
            String sellerUsername) {
        return publicLinkServiceTemplate.execute(
                new ProcessCallback<YogaClassUpsertRequest, YogaResultResponse<YogaClassModel>>() {
                    @Override
                    public YogaClassUpsertRequest getRequest() {
                        return request;
                    }

                    @Override
                    public void preProcess(YogaClassUpsertRequest req) {
                        Assert.hasText(req.getToken(), "Link token is required.");
                        Assert.hasText(sellerUsername, "Seller identity is required.");
                        Assert.hasText(req.getTitle(), "Class title is required.");
                    }

                    @Override
                    public YogaResultResponse<YogaClassModel> process() {
                        YogaClassModel draft = YogaClassModel.builder()
                                .dayOfWeek(req0(request.getDayOfWeek()))
                                .startTime(request.getStartTime())
                                .endTime(request.getEndTime())
                                .title(request.getTitle().trim())
                                .coach(request.getCoach() == null ? null : request.getCoach().trim())
                                .capacity(request.getCapacity() == null ? 1 : request.getCapacity())
                                .active(request.getActive())
                                .build();
                        YogaClassModel saved = request.getClassCode() == null || request.getClassCode().isBlank()
                                ? yogaClassDomain.createClass(request.getToken(), sellerUsername, draft)
                                : yogaClassDomain.updateClass(request.getToken(), sellerUsername,
                                        request.getClassCode(), draft);
                        return YogaResultResponse.of(saved);
                    }
                });
    }

    /**
     * Copy one class's schedule info onto the seller's chosen date + time
     * targets. The domain returns per-target outcomes rather than throwing, so
     * a partly valid batch still creates what it can.
     */
    public Result<YogaResultResponse<YogaClassCopyModel>> copyClass(YogaClassCopyRequest request,
            String sellerUsername) {
        return publicLinkServiceTemplate.execute(
                new ProcessCallback<YogaClassCopyRequest, YogaResultResponse<YogaClassCopyModel>>() {
                    @Override
                    public YogaClassCopyRequest getRequest() {
                        return request;
                    }

                    @Override
                    public void preProcess(YogaClassCopyRequest req) {
                        Assert.hasText(req.getToken(), "Link token is required.");
                        Assert.hasText(sellerUsername, "Seller identity is required.");
                        Assert.hasText(req.getClassCode(), "A class must be selected.");
                        Assert.notEmpty(req.getTargets(), "At least one target date is required.");
                    }

                    @Override
                    public YogaResultResponse<YogaClassCopyModel> process() {
                        return YogaResultResponse.of(
                                yogaClassDomain.copyClass(request.getToken(), sellerUsername, request));
                    }
                });
    }

    public Result<Void> deleteClass(String token, String classCode, String sellerUsername) {
        return publicLinkServiceTemplate.execute(new ProcessCallback<Void, Void>() {
            @Override
            public Void getRequest() {
                return null;
            }

            @Override
            public void preProcess(Void req) {
                Assert.hasText(token, "Link token is required.");
                Assert.hasText(classCode, "Class code is required.");
            }

            @Override
            public Void process() {
                yogaClassDomain.deleteClass(token, classCode, sellerUsername);
                return null;
            }
        });
    }

    public Result<List<SellerPlanModel>> listPlans(String token, String sellerUsername) {
        return publicLinkServiceTemplate.execute(new ProcessCallback<String, List<SellerPlanModel>>() {
            @Override
            public String getRequest() {
                return token;
            }

            @Override
            public void preProcess(String req) {
                Assert.hasText(req, "Link token is required.");
                Assert.hasText(sellerUsername, "Seller identity is required.");
            }

            @Override
            public List<SellerPlanModel> process() {
                return sellerPaymentPlanDomain.listPlans(token, sellerUsername);
            }
        });
    }

    public Result<YogaResultResponse<SellerPlanModel>> createPlan(SellerPlanUpsertRequest request,
            String sellerUsername) {
        return publicLinkServiceTemplate.execute(
                new ProcessCallback<SellerPlanUpsertRequest, YogaResultResponse<SellerPlanModel>>() {
                    @Override
                    public SellerPlanUpsertRequest getRequest() {
                        return request;
                    }

                    @Override
                    public void preProcess(SellerPlanUpsertRequest req) {
                        Assert.hasText(req.getToken(), "Link token is required.");
                        Assert.hasText(sellerUsername, "Seller identity is required.");
                    }

                    @Override
                    public YogaResultResponse<SellerPlanModel> process() {
                        SellerPlanModel plan = sellerPaymentPlanDomain.createPlan(request.getToken(),
                                sellerUsername, request.getAccount(), request.getBuyerEmail(),
                                request.getTotalDays() == null ? 0 : request.getTotalDays(),
                                request.getAmountVnd(), request.getQuotaType());
                        return YogaResultResponse.of(plan);
                    }
                });
    }

    /**
     * Buyer-plan account picker: four-group, first-nonempty search over the
     * authoritative identity service. Ownership of the page is asserted inside
     * the domain before any identity lookup.
     */
    public Result<SellerPlanAccountSearchResponse> searchPlanAccounts(String token, String query,
            int page, int size, String sellerUsername) {
        return publicLinkServiceTemplate.execute(new ProcessCallback<Void, SellerPlanAccountSearchResponse>() {
            @Override
            public Void getRequest() {
                return null;
            }

            @Override
            public void preProcess(Void req) {
                Assert.hasText(token, "Link token is required.");
                Assert.hasText(sellerUsername, "Seller identity is required.");
            }

            @Override
            public SellerPlanAccountSearchResponse process() {
                int safePage = Math.max(0, page);
                int safeSize = size <= 0 ? 20 : Math.min(size, 50);
                String safeQuery = query == null ? "" : query.trim();
                if (safeQuery.length() > 100) {
                    safeQuery = safeQuery.substring(0, 100);
                }
                return sellerPaymentPlanDomain.searchAccounts(token, sellerUsername, safeQuery, safePage, safeSize);
            }
        });
    }

    public Result<YogaResultResponse<SellerPlanModel>> updatePlan(SellerPlanUpsertRequest request,
            String sellerUsername) {
        return publicLinkServiceTemplate.execute(
                new ProcessCallback<SellerPlanUpsertRequest, YogaResultResponse<SellerPlanModel>>() {
                    @Override
                    public SellerPlanUpsertRequest getRequest() {
                        return request;
                    }

                    @Override
                    public void preProcess(SellerPlanUpsertRequest req) {
                        Assert.hasText(req.getToken(), "Link token is required.");
                        Assert.hasText(req.getSellerPlanCode(), "Plan code is required.");
                    }

                    @Override
                    public YogaResultResponse<SellerPlanModel> process() {
                        SellerPlanModel plan = sellerPaymentPlanDomain.updatePlan(request.getToken(),
                                sellerUsername, request.getSellerPlanCode(), request.getTotalDays(),
                                request.getAmountVnd(), request.getBuyerEmail(), request.getState(),
                                request.getQuotaType());
                        return YogaResultResponse.of(plan);
                    }
                });
    }

    public Result<YogaResultResponse<SellerPlanModel>> resendPlanLink(String token, String sellerPlanCode,
            String sellerUsername) {
        return publicLinkServiceTemplate.execute(
                new ProcessCallback<Void, YogaResultResponse<SellerPlanModel>>() {
                    @Override
                    public Void getRequest() {
                        return null;
                    }

                    @Override
                    public void preProcess(Void req) {
                        Assert.hasText(token, "Link token is required.");
                        Assert.hasText(sellerPlanCode, "Plan code is required.");
                    }

                    @Override
                    public YogaResultResponse<SellerPlanModel> process() {
                        return YogaResultResponse.of(
                                sellerPaymentPlanDomain.resendLink(token, sellerUsername, sellerPlanCode));
                    }
                });
    }

    public Result<List<YogaBookingModel>> listBookings(YogaRangeRequest request, String sellerUsername) {
        return publicLinkServiceTemplate.execute(new ProcessCallback<YogaRangeRequest, List<YogaBookingModel>>() {
            @Override
            public YogaRangeRequest getRequest() {
                return request;
            }

            @Override
            public void preProcess(YogaRangeRequest req) {
                Assert.hasText(req.getToken(), "Link token is required.");
                Assert.hasText(sellerUsername, "Seller identity is required.");
            }

            @Override
            public List<YogaBookingModel> process() {
                return yogaBookingDomain.sellerBookings(request.getToken(), sellerUsername,
                        parseDate(request.getFromDate()), parseDate(request.getToDate()));
            }
        });
    }

    public Result<YogaResultResponse<YogaBookingModel>> toggleBooking(YogaBookingToggleRequest request,
            String sellerUsername) {
        return publicLinkServiceTemplate.execute(
                new ProcessCallback<YogaBookingToggleRequest, YogaResultResponse<YogaBookingModel>>() {
                    @Override
                    public YogaBookingToggleRequest getRequest() {
                        return request;
                    }

                    @Override
                    public void preProcess(YogaBookingToggleRequest req) {
                        Assert.hasText(req.getToken(), "Link token is required.");
                        Assert.hasText(req.getBookingCode(), "Booking code is required.");
                    }

                    @Override
                    public YogaResultResponse<YogaBookingModel> process() {
                        return YogaResultResponse.of(yogaBookingDomain.toggleBooking(request.getToken(),
                                sellerUsername, request.getBookingCode(),
                                Boolean.TRUE.equals(request.getPaid()), Boolean.TRUE.equals(request.getAttended())));
                    }
                });
    }

    /** Yoga environments owned by the seller, for the setup-page selector. */
    public Result<List<YogaEnvModel>> myYogaEnvironments(String sellerUsername) {
        return publicLinkServiceTemplate.execute(new ProcessCallback<String, List<YogaEnvModel>>() {
            @Override
            public String getRequest() {
                return sellerUsername;
            }

            @Override
            public void preProcess(String req) {
                Assert.hasText(sellerUsername, "Seller identity is required.");
            }

            @Override
            public List<YogaEnvModel> process() {
                return coreYogaEnvironmentService.findYogaEnvsBySeller(sellerUsername);
            }
        });
    }

    private int req0(Integer value) {
        return value == null ? 0 : value;
    }

    // ─── Admin passthrough ───────────────────────────────────────────────────
    // The admin console manages any environment, so the caller identity is not
    // the page owner. Ownership is resolved from the link token itself and the
    // seller-scoped flows then run exactly as they do for the seller.

    public Result<List<YogaClassModel>> listClassesForAdmin(String token) {
        return listClasses(token, ownerOf(token));
    }

    public Result<YogaResultResponse<YogaClassModel>> upsertClassForAdmin(YogaClassUpsertRequest request) {
        return upsertClass(request, ownerOf(request == null ? null : request.getToken()));
    }

    public Result<YogaResultResponse<YogaClassCopyModel>> copyClassForAdmin(YogaClassCopyRequest request) {
        return copyClass(request, ownerOf(request == null ? null : request.getToken()));
    }

    public Result<Void> deleteClassForAdmin(String token, String classCode) {
        return deleteClass(token, classCode, ownerOf(token));
    }

    public Result<List<SellerPlanModel>> listPlansForAdmin(String token) {
        return listPlans(token, ownerOf(token));
    }

    public Result<YogaResultResponse<YogaBookingModel>> toggleBookingForAdmin(YogaBookingToggleRequest request) {
        return toggleBooking(request, ownerOf(request == null ? null : request.getToken()));
    }

    /**
     * Seller's second dialog step after booking on a buyer's behalf: a pure
     * paid/not-paid correction that leaves attendance untouched.
     */
    public Result<YogaResultResponse<YogaBookingModel>> setPayment(YogaBookingPaymentRequest request,
            String sellerUsername) {
        return publicLinkServiceTemplate.execute(
                new ProcessCallback<YogaBookingPaymentRequest, YogaResultResponse<YogaBookingModel>>() {
                    @Override
                    public YogaBookingPaymentRequest getRequest() {
                        return request;
                    }

                    @Override
                    public void preProcess(YogaBookingPaymentRequest req) {
                        Assert.hasText(req.getToken(), "Link token is required.");
                        Assert.hasText(req.getBookingCode(), "Booking code is required.");
                        Assert.notNull(req.getPaid(), "A payment status is required.");
                    }

                    @Override
                    public YogaResultResponse<YogaBookingModel> process() {
                        return YogaResultResponse.of(yogaBookingDomain.setPaid(request.getToken(),
                                sellerUsername, request.getBookingCode(), Boolean.TRUE.equals(request.getPaid())));
                    }
                });
    }

    public Result<YogaResultResponse<YogaBookingModel>> setPaymentForAdmin(YogaBookingPaymentRequest request) {
        return setPayment(request, ownerOf(request == null ? null : request.getToken()));
    }

    private String ownerOf(String token) {
        // A blank token stays blank: the wrapped flow's own preProcess raises
        // the 400, so a malformed request never degenerates into a 500 here.
        if (token == null || token.isBlank()) {
            return "";
        }
        return yogaEnvAccess.resolveForRead(token).getSellerUsername();
    }

    private LocalDate parseDate(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value.trim().substring(0, Math.min(10, value.trim().length())));
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid date: " + value);
        }
    }
}
