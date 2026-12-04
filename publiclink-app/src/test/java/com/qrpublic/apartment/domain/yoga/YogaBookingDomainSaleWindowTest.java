package com.qrpublic.apartment.domain.yoga;

import com.qrpublic.apartment.core.model.YogaBookingModel;
import com.qrpublic.apartment.core.model.YogaClassModel;
import com.qrpublic.apartment.core.model.YogaEnvModel;
import com.qrpublic.apartment.core.model.YogaOccurrenceModel;
import com.qrpublic.apartment.core.service.CoreNotificationService;
import com.qrpublic.apartment.core.service.CoreSellerPaymentPlanService;
import com.qrpublic.apartment.core.service.CoreYogaBookingService;
import com.qrpublic.apartment.core.service.CoreYogaClassService;
import com.qrpublic.apartment.exception.ApplicationException;
import com.qrpublic.apartment.service.AccountPasswordStatusService;
import com.qrpublic.apartment.service.CallerRoleService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A yoga class is a weekly recurring template, but its occurrences only exist
 * inside the environment's paid sale window. These tests pin that a closed
 * window cannot present the template as bookable in a later week while the
 * current week's occurrence is already past.
 */
@ExtendWith(MockitoExtension.class)
class YogaBookingDomainSaleWindowTest {

    private static final long START_MILLIS = 1_000L;
    private static final long END_MILLIS = 2_000L;
    private static final LocalDate SALE_START = LocalDate.of(2026, 11, 26);
    private static final LocalDate SALE_END = LocalDate.of(2026, 11, 30);
    private static final LocalDate TODAY = LocalDate.of(2026, 11, 30);

    @Mock
    private YogaEnvAccess yogaEnvAccess;
    @Mock
    private CoreYogaClassService coreYogaClassService;
    @Mock
    private CoreYogaBookingService coreYogaBookingService;
    @Mock
    private CoreSellerPaymentPlanService coreSellerPaymentPlanService;
    @Mock
    private CoreNotificationService coreNotificationService;
    @Mock
    private AccountPasswordStatusService accountPasswordStatusService;
    @Mock
    private CallerRoleService callerRoleService;
    @InjectMocks
    private YogaBookingDomain domain;

    /**
     * The seller-vs-buyer view is decided by the role service: ownership for
     * these tests, since none of them is about an admin caller.
     */
    @BeforeEach
    void ownerCountsAsTheSeller() {
        lenient().when(callerRoleService.isOwnerOrAdmin(any(), any()))
                .thenAnswer(call -> Objects.equals(call.getArgument(0), call.getArgument(1)));
    }

    private YogaEnvModel environment() {
        return YogaEnvModel.builder()
                .envId("env-1")
                .requestUUID("req-1")
                .sellerUsername("seller01")
                .active(true)
                .willStartedAtMillis(START_MILLIS)
                .willEndedAtMillis(END_MILLIS)
                .build();
    }

    private YogaClassModel mondayClass() {
        return YogaClassModel.builder()
                .classCode("class-mon")
                .envId("env-1")
                .dayOfWeek(1)
                .startTime("06:00")
                .endTime("07:00")
                .title("Basic")
                .coach("Sharsam")
                .capacity(10)
                .build();
    }

    private void stubReadWindow() {
        when(yogaEnvAccess.resolveForRead("token")).thenReturn(environment());
        // Seller reads keep the days before the window opens, so this stub is
        // only consumed by the buyer paths.
        lenient().when(yogaEnvAccess.dbDateOf(START_MILLIS)).thenReturn(SALE_START);
        when(yogaEnvAccess.dbDateOf(END_MILLIS)).thenReturn(SALE_END);
        when(coreYogaClassService.findActiveByEnv("env-1")).thenReturn(List.of(mondayClass()));
    }

    @Test
    void buyerCalendarStopsAtTheEndOfTheSaleWindow() {
        stubReadWindow();

        List<YogaOccurrenceModel> items = domain.calendar("token", LocalDate.of(2026, 12, 4), null);

        assertThat(items).isEmpty();
    }

    @Test
    void buyerCalendarClipsTheWeekThatStraddlesTheEndOfTheSaleWindow() {
        stubReadWindow();
        when(coreYogaBookingService.countBookedByEnvRange("env-1", LocalDate.of(2026, 11, 27), SALE_END))
                .thenReturn(Map.of());
        when(yogaEnvAccess.scheduleToday()).thenReturn(TODAY);
        when(yogaEnvAccess.scheduleNowTime()).thenReturn(LocalTime.of(10, 0));

        List<YogaOccurrenceModel> items = domain.calendar("token", LocalDate.of(2026, 11, 27), null);

        assertThat(items).hasSize(1);
        YogaOccurrenceModel occurrence = items.get(0);
        assertThat(occurrence.getDate()).isEqualTo("2026-11-30");
        assertThat(occurrence.isPast()).isTrue();
    }

    @Test
    void sellerCalendarAlsoStopsAfterTheSaleWindow() {
        stubReadWindow();

        List<YogaOccurrenceModel> items = domain.calendar("token", LocalDate.of(2026, 12, 4), "seller01");

        assertThat(items).isEmpty();
    }

    @Test
    void sellerCalendarKeepsTheDaysBeforeTheWindowOpens() {
        stubReadWindow();
        when(coreYogaBookingService.countBookedByEnvRange("env-1", LocalDate.of(2026, 11, 23),
                LocalDate.of(2026, 11, 29))).thenReturn(Map.of());
        when(yogaEnvAccess.scheduleToday()).thenReturn(TODAY);
        when(yogaEnvAccess.scheduleNowTime()).thenReturn(LocalTime.of(10, 0));

        List<YogaOccurrenceModel> items = domain.calendar("token", LocalDate.of(2026, 11, 23), "seller01");

        assertThat(items).hasSize(1);
        assertThat(items.get(0).getDate()).isEqualTo("2026-11-23");
    }

    @Test
    void buyerCalendarDoesNotShowDaysBeforeTheWindowOpens() {
        stubReadWindow();
        when(coreYogaBookingService.countBookedByEnvRange("env-1", SALE_START, LocalDate.of(2026, 11, 29)))
                .thenReturn(Map.of());

        List<YogaOccurrenceModel> items = domain.calendar("token", LocalDate.of(2026, 11, 23), null);

        assertThat(items).isEmpty();
    }

    @Test
    void bookingADateAfterTheSaleWindowIsRefused() {
        when(yogaEnvAccess.resolveForBooking("token")).thenReturn(environment());
        when(yogaEnvAccess.scheduleToday()).thenReturn(TODAY);
        when(yogaEnvAccess.dbDateOf(END_MILLIS)).thenReturn(SALE_END);
        when(coreYogaClassService.findByCode("class-mon")).thenReturn(mondayClass());

        assertThatThrownBy(() -> domain.book("token", "class-mon", LocalDate.of(2026, 12, 7),
                "Walk-in", null, null, null, false))
                .isInstanceOf(ApplicationException.class)
                .hasMessage("This class is outside the sale window.");
    }

    @Test
    void bookingInsideTheWindowStillReachesTheBookingService() {
        when(yogaEnvAccess.resolveForBooking("token")).thenReturn(environment());
        when(yogaEnvAccess.scheduleToday()).thenReturn(TODAY);
        when(yogaEnvAccess.dbDateOf(END_MILLIS)).thenReturn(SALE_END);
        when(coreYogaClassService.findByCode("class-mon")).thenReturn(mondayClass());
        YogaBookingModel saved = YogaBookingModel.builder().bookingCode("booking-1").build();
        when(coreYogaBookingService.book("class-mon", SALE_END, null, "Walk-in", null,
                YogaBookingDomain.MODE_PAYG, null, null)).thenReturn(saved);

        YogaBookingModel result = domain.book("token", "class-mon", SALE_END, "Walk-in", null, null, null, false);

        assertThat(result).isSameAs(saved);
        verify(coreYogaBookingService).book("class-mon", SALE_END, null, "Walk-in", null,
                YogaBookingDomain.MODE_PAYG, null, null);
    }
}
