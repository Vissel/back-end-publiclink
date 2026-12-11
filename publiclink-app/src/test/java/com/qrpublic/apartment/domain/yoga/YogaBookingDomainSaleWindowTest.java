package com.qrpublic.apartment.domain.yoga;

import com.qrpublic.apartment.core.model.SellerPlanModel;
import com.qrpublic.apartment.core.model.YogaBookingModel;
import com.qrpublic.apartment.core.model.YogaClassModel;
import com.qrpublic.apartment.core.model.YogaEnvModel;
import com.qrpublic.apartment.core.model.YogaOccurrenceModel;
import com.qrpublic.apartment.core.service.CoreNotificationService;
import com.qrpublic.apartment.core.service.CoreSellerPaymentPlanService;
import com.qrpublic.apartment.core.service.CoreYogaBookingService;
import com.qrpublic.apartment.core.service.CoreYogaClassService;
import com.qrpublic.apartment.exception.ApplicationException;
import com.qrpublic.apartment.entity.YogaBooking;
import com.qrpublic.apartment.entity.YogaClass;
import com.qrpublic.apartment.repository.YogaBookingRepository;
import com.qrpublic.apartment.repository.YogaClassRepository;
import com.qrpublic.apartment.service.AccountPasswordStatusService;
import com.qrpublic.apartment.service.CallerRoleService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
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

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = { "PLAN", "PAY_AS_YOU_GO" })
    void aPackageOwnerIsNeverTurnedIntoAPayAsYouGoBooking(String mode) {
        when(yogaEnvAccess.resolveForBooking("token")).thenReturn(environment());
        when(yogaEnvAccess.scheduleToday()).thenReturn(TODAY);
        when(yogaEnvAccess.dbDateOf(END_MILLIS)).thenReturn(SALE_END);
        when(coreYogaClassService.findByCode("class-mon")).thenReturn(mondayClass());
        // the buyer owns a package, but none of its windows covers this date
        when(coreSellerPaymentPlanService.findPlanForDate("env-1", "buyer01", SALE_END)).thenReturn(null);
        when(coreSellerPaymentPlanService.findPlansByEnvAndBuyer("env-1", "buyer01"))
                .thenReturn(List.of(SellerPlanModel.builder()
                        .sellerPlanCode("plan-1")
                        .buyerUsername("buyer01")
                        .build()));

        // it must be refused, never silently saved as an unpaid walk-in that
        // would ask an already-paying buyer for a bank transfer
        assertThatThrownBy(() -> domain.book("token", "class-mon", SALE_END, null, null, mode,
                "buyer01", false))
                .isInstanceOf(ApplicationException.class)
                .hasMessage("None of this buyer's plans covers this class date.");
        verify(coreYogaBookingService, never())
                .book(any(), any(), any(), any(), any(), any(), any(), any());
    }

    private void stubBookingWindow() {
        when(yogaEnvAccess.resolveForBooking("token")).thenReturn(environment());
        when(yogaEnvAccess.scheduleToday()).thenReturn(TODAY);
        when(yogaEnvAccess.dbDateOf(END_MILLIS)).thenReturn(SALE_END);
        when(coreYogaClassService.findByCode("class-mon")).thenReturn(mondayClass());
    }

    @ParameterizedTest
    @CsvSource({ "DAYS,", "DAYS,PLAN", "DAYS,PAY_AS_YOU_GO",
            "BOOKINGS,", "BOOKINGS,PLAN", "BOOKINGS,PAY_AS_YOU_GO" })
    void packageBookingsArePersistedPaidEvenWithAStalePaygSelection(String quotaType, String mode) {
        stubBookingWindow();
        when(coreSellerPaymentPlanService.findPlanForDate("env-1", "buyer01", SALE_END))
                .thenReturn(SellerPlanModel.builder()
                        .sellerPlanCode("plan-1").buyerUsername("buyer01").buyerName("Buyer One")
                        .state("ACTIVE").quotaType(quotaType).remainingDays(5).build());
        when(accountPasswordStatusService.isPasswordSet("buyer01")).thenReturn(true);
        when(coreSellerPaymentPlanService.consumeQuota("plan-1", true, SALE_END)).thenReturn(7L);

        // Exercise real booking persistence/mapping, not a mocked paid response.
        CoreYogaBookingService bookingService = new CoreYogaBookingService();
        YogaBookingRepository bookings = mock(YogaBookingRepository.class);
        YogaClassRepository classes = mock(YogaClassRepository.class);
        ReflectionTestUtils.setField(bookingService, "yogaBookingRepository", bookings);
        ReflectionTestUtils.setField(bookingService, "yogaClassRepository", classes);
        ReflectionTestUtils.setField(domain, "coreYogaBookingService", bookingService);
        YogaClass yogaClass = new YogaClass();
        yogaClass.setClassId(1L);
        yogaClass.setClassCode("class-mon");
        yogaClass.setDayOfWeek(1);
        yogaClass.setCapacity(10);
        yogaClass.setActive(true);
        when(classes.findByClassCodeForUpdate("class-mon")).thenReturn(Optional.of(yogaClass));
        when(bookings.save(any(YogaBooking.class))).thenAnswer(invocation -> {
            YogaBooking entity = invocation.getArgument(0);
            assertThat(entity.isPaid()).isTrue();
            assertThat(entity.getPaymentMode()).isEqualTo("PLAN");
            assertThat(entity.getSellerPlanId()).isEqualTo(7L);
            return entity;
        });

        YogaBookingModel result = domain.book("token", "class-mon", SALE_END, "Typed name", null,
                mode, "buyer01", false);

        assertThat(result.isPaid()).isTrue();
        assertThat(result.getPaymentMode()).isEqualTo("PLAN");
        assertThat(result.getBuyerUsername()).isEqualTo("buyer01");
        assertThat(result.getBuyerName()).isEqualTo("Buyer One");
        verify(coreSellerPaymentPlanService).consumeQuota("plan-1", true, SALE_END);
        verify(bookings).save(any(YogaBooking.class));
    }

    @Test
    void explicitPlanWithoutAuthenticationIsRejectedInsteadOfCreatingAGuestBooking() {
        stubBookingWindow();
        assertThatThrownBy(() -> domain.book("token", "class-mon", SALE_END, "Buyer One", null,
                "PLAN", "", false))
                .isInstanceOfSatisfying(ApplicationException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(401));
        verifyNoInteractions(coreYogaBookingService);
    }

    @Test
    void explicitPlanWithoutAPackageIsNotDowngradedToPayg() {
        stubBookingWindow();
        assertThatThrownBy(() -> domain.book("token", "class-mon", SALE_END, "Buyer One", null,
                "PLAN", "buyer01", false))
                .isInstanceOf(ApplicationException.class)
                .hasMessage("This buyer has no payment plan on this page.");
        verifyNoInteractions(coreYogaBookingService);
    }

    @Test
    void buyerWithoutAPackageStillUsesPayg() {
        stubBookingWindow();
        YogaBookingModel saved = YogaBookingModel.builder().paymentMode("PAY_AS_YOU_GO").paid(false).build();
        when(coreYogaBookingService.book("class-mon", SALE_END, "buyer01", "Buyer One", null,
                YogaBookingDomain.MODE_PAYG, "buyer01", null)).thenReturn(saved);
        assertThat(domain.book("token", "class-mon", SALE_END, "Buyer One", null, null,
                "buyer01", false)).isSameAs(saved);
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
