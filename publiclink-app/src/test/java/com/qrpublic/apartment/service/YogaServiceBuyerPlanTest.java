package com.qrpublic.apartment.service;

import com.qrpublic.apartment.core.model.SellerPlanModel;
import com.qrpublic.apartment.core.model.YogaBookingModel;
import com.qrpublic.apartment.domain.transferinfo.EnvironmentTransferDomain;
import com.qrpublic.apartment.yoga.request.YogaBookRequest;
import com.qrpublic.apartment.core.model.YogaEnvModel;
import com.qrpublic.apartment.core.service.CoreSellerPaymentPlanService;
import com.qrpublic.apartment.core.service.CoreUserService;
import com.qrpublic.apartment.domain.buyerplan.PasswordSetupDomain;
import com.qrpublic.apartment.domain.yoga.YogaBookingDomain;
import com.qrpublic.apartment.domain.yoga.YogaEnvAccess;
import com.qrpublic.apartment.template.model.Result;
import com.qrpublic.apartment.template.service.PublicLinkServiceTemplate;
import com.qrpublic.apartment.yoga.request.YogaCalendarRequest;
import com.qrpublic.apartment.yoga.response.YogaOccurrencesResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The buyer countdown banner is only useful when the calendar response carries
 * the buyer's current plan summary. The summary must come from the same
 * creation-date validity window used by booking eligibility.
 */
@ExtendWith(MockitoExtension.class)
class YogaServiceBuyerPlanTest {

        @Spy
        private PublicLinkServiceTemplate publicLinkServiceTemplate = new PublicLinkServiceTemplate();
        @Mock
        private YogaBookingDomain yogaBookingDomain;
        @Mock
        private YogaEnvAccess yogaEnvAccess;
        @Mock
        private PasswordSetupDomain passwordSetupDomain;
        @Mock
        private CoreUserService coreUserService;
        @Mock
        private CoreSellerPaymentPlanService coreSellerPaymentPlanService;
        @Mock
        private CallerRoleService callerRoleService;
        @Mock
        private EnvironmentTransferDomain environmentTransferDomain;
        @InjectMocks
        private YogaService service;

        private YogaEnvModel environment() {
                return YogaEnvModel.builder()
                                .envId("env-1")
                                .sellerUsername("seller01")
                                .productName("Yoga")
                                .build();
        }

        private SellerPlanModel countdownPlan() {
                return SellerPlanModel.builder()
                                .sellerPlanCode("plan-1")
                                .envId("env-1")
                                .buyerUsername("buyer01")
                                .quotaType(SellerPlanModel.QUOTA_DAYS)
                                .totalDays(7)
                                .usedDays(2)
                                .remainingDays(5)
                                .validFrom("2026-11-26")
                                .validUntil("2026-12-02")
                                .expired(false)
                                .state("ACTIVE")
                                .build();
        }

        @Test
        void calendarAttachesTheBuyersCountdownPlan() {
                YogaCalendarRequest request = new YogaCalendarRequest();
                request.setToken("token");
                request.setWeekStart("2026-11-28");
                when(yogaBookingDomain.calendar("token", LocalDate.of(2026, 11, 28), "buyer01"))
                                .thenReturn(List.of());
                when(yogaEnvAccess.resolveForRead("token")).thenReturn(environment());
                when(yogaEnvAccess.scheduleNow())
                                .thenReturn(ZonedDateTime.of(2026, 11, 28, 10, 0, 0, 0, ZoneId.of("Asia/Ho_Chi_Minh")));
                when(coreSellerPaymentPlanService.findByEnvAndBuyer("env-1", "buyer01"))
                                .thenReturn(countdownPlan());

                Result<YogaOccurrencesResponse> result = service.calendar(request, "buyer01");

                assertThat(result.isSuccess()).isTrue();
                assertThat(result.getData().getBuyerPlan().getRemainingDays()).isEqualTo(5);
                assertThat(result.getData().getBuyerPlan().getValidUntil()).isEqualTo("2026-12-02");
        }

        private YogaBookRequest bookingRequest() {
                YogaBookRequest request = new YogaBookRequest();
                request.setToken("token");
                request.setClassCode("class-1");
                request.setDate("2026-11-28");
                return request;
        }

        @ParameterizedTest
        @CsvSource({ "PLAN,true", "PLAN,false", "PAY_AS_YOU_GO,true" })
        void paidOrPackageResponseNeverRequestsTransfer(String mode, boolean paid) {
                when(yogaEnvAccess.resolveForRead("token")).thenReturn(environment());
                YogaBookingModel booking = YogaBookingModel.builder().bookingCode("booking-1")
                                .paymentMode(mode).paid(paid).build();
                when(yogaBookingDomain.book("token", "class-1", LocalDate.of(2026, 11, 28),
                                null, null, null, "buyer01", false)).thenReturn(booking);

                var result = service.book(bookingRequest(), "buyer01");

                assertThat(result.isSuccess()).isTrue();
                assertThat(result.getData().getBooking()).isSameAs(booking);
                assertThat(result.getData().isRequiresConfirmation()).isFalse();
                assertThat(result.getData().getTransferInfo()).isNull();
                assertThat(result.getData().getAmount()).isNull();
                assertThat(result.getData().getConfirmToken()).isNull();
                verifyNoInteractions(environmentTransferDomain);
                verify(yogaBookingDomain, never()).issueConfirmCapability("booking-1");
        }

        @Test
        void unpaidGuestStillReceivesConfirmationCapability() {
                when(yogaEnvAccess.resolveForRead("token")).thenReturn(environment());
                when(yogaBookingDomain.book("token", "class-1", LocalDate.of(2026, 11, 28),
                                null, null, null, "", false)).thenReturn(YogaBookingModel.builder()
                                                .bookingCode("booking-1").paymentMode("PAY_AS_YOU_GO").paid(false)
                                                .build());
                when(yogaBookingDomain.issueConfirmCapability("booking-1")).thenReturn("test-capability");

                var result = service.book(bookingRequest(), "");

                assertThat(result.isSuccess()).isTrue();
                assertThat(result.getData().isRequiresConfirmation()).isTrue();
                assertThat(result.getData().getBooking().isPaid()).isFalse();
                assertThat(result.getData().getConfirmToken()).isEqualTo("test-capability");
        }

        @Test
        void theSellerNeverReceivesABuyerPlanSummary() {
                YogaCalendarRequest request = new YogaCalendarRequest();
                request.setToken("token");
                request.setWeekStart("2026-11-28");
                when(yogaBookingDomain.calendar("token", LocalDate.of(2026, 11, 28), "seller01"))
                                .thenReturn(List.of());
                when(yogaEnvAccess.resolveForRead("token")).thenReturn(environment());
                when(yogaEnvAccess.scheduleNow())
                                .thenReturn(ZonedDateTime.of(2026, 11, 28, 10, 0, 0, 0, ZoneId.of("Asia/Ho_Chi_Minh")));
                when(callerRoleService.isOwnerOrAdmin("seller01", "seller01")).thenReturn(true);

                Result<YogaOccurrencesResponse> result = service.calendar(request, "seller01");

                assertThat(result.isSuccess()).isTrue();
                assertThat(result.getData().isSellerView()).isTrue();
                assertThat(result.getData().getBuyerPlan()).isNull();
                verify(coreSellerPaymentPlanService, never()).findByEnvAndBuyer("env-1", "seller01");
        }
}
