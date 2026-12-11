package com.qrpublic.apartment.core.service;

import com.qrpublic.apartment.core.model.SellerPlanModel;
import com.qrpublic.apartment.entity.SaleEnvironment;
import com.qrpublic.apartment.entity.SellerPaymentPlan;
import com.qrpublic.apartment.exception.ApplicationException;
import com.qrpublic.apartment.repository.SaleEnvironmentRepository;
import com.qrpublic.apartment.repository.SellerPaymentPlanRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A DAYS package is a fixed calendar window, not a bucket charged by bookings.
 * Its countdown advances every day even when the buyer makes no reservation;
 * BOOKINGS packages retain their original per-booking behavior.
 */
@ExtendWith(MockitoExtension.class)
class CoreSellerPaymentPlanQuotaTest {

        private static final LocalDate TODAY = LocalDate.of(2026, 11, 28);

        @Mock
        private SellerPaymentPlanRepository sellerPaymentPlanRepository;
        @Mock
        private SaleEnvironmentRepository saleEnvironmentRepository;
        @Mock
        private CoreTimezoneService coreTimezoneService;
        @InjectMocks
        private CoreSellerPaymentPlanService service;

        private SellerPaymentPlan plan(String quotaType, int total, int usedDays, int usedBookings,
                        LocalDate validFrom, LocalDate validUntil) {
                SellerPaymentPlan plan = new SellerPaymentPlan();
                plan.setSellerPlanId(7L);
                plan.setSellerPlanCode("plan-1");
                SaleEnvironment env = new SaleEnvironment();
                env.setEnvId("env-1");
                plan.setSaleEnvironment(env);
                plan.setQuotaType(quotaType);
                plan.setTotalDays(total);
                plan.setUsedDays(usedDays);
                plan.setUsedBookings(usedBookings);
                plan.setValidFrom(validFrom);
                plan.setValidUntil(validUntil);
                plan.setState("ACTIVE");
                plan.setAmountVnd(new BigDecimal("15000"));
                return plan;
        }

        private SellerPaymentPlan daysPlan(int total, LocalDate validFrom) {
                return plan(SellerPaymentPlan.QUOTA_DAYS, total, 0, 0,
                                validFrom, validFrom.plusDays(total - 1L));
        }

        private void todayIs(LocalDate date) {
                when(coreTimezoneService.getToday()).thenReturn(date);
        }

        @Test
        void creatingADaysPlanStartsAnInclusiveWindowToday() {
                SaleEnvironment env = new SaleEnvironment();
                env.setEnvId("env-1");
                todayIs(TODAY);
                when(saleEnvironmentRepository.findById("env-1")).thenReturn(Optional.of(env));
                when(sellerPaymentPlanRepository.findByEnvIdAndBuyerUsername("env-1", "buyer"))
                                .thenReturn(List.of());
                when(sellerPaymentPlanRepository.save(any(SellerPaymentPlan.class)))
                                .thenAnswer(invocation -> invocation.getArgument(0));

                SellerPlanModel result = service.createPlan("env-1", "seller", "Buyer", "buyer", null,
                                7, new BigDecimal("15000"), SellerPaymentPlan.QUOTA_DAYS);

                assertThat(result.getValidFrom()).isEqualTo("2026-11-28");
                assertThat(result.getValidUntil()).isEqualTo("2026-12-04");
                assertThat(result.getUsedDays()).isZero();
                assertThat(result.getRemainingDays()).isEqualTo(7);
                assertThat(result.isExpired()).isFalse();
        }

        @Test
        void aDaysPlanCountsDownWithoutAnyBooking() {
                SellerPaymentPlan plan = daysPlan(7, TODAY.minusDays(2));
                todayIs(TODAY);
                when(sellerPaymentPlanRepository.findByEnvIdAndBuyerUsername("env-1", "buyer"))
                                .thenReturn(List.of(plan));

                SellerPlanModel result = service.findByEnvAndBuyer("env-1", "buyer");

                assertThat(result.getUsedBookings()).isZero();
                assertThat(result.getUsedDays()).isEqualTo(2);
                assertThat(result.getRemainingDays()).isEqualTo(5);
                assertThat(result.isExpired()).isFalse();
        }

        @Test
        void theLastValidityDayStillHasOneDayLeft() {
                SellerPaymentPlan plan = daysPlan(7, TODAY.minusDays(6));
                todayIs(TODAY);
                when(sellerPaymentPlanRepository.findByEnvIdAndBuyerUsername("env-1", "buyer"))
                                .thenReturn(List.of(plan));

                SellerPlanModel result = service.findByEnvAndBuyer("env-1", "buyer");

                assertThat(result.getUsedDays()).isEqualTo(6);
                assertThat(result.getRemainingDays()).isEqualTo(1);
                assertThat(result.isExpired()).isFalse();
        }

        @Test
        void theDayAfterTheInclusiveEndDateIsExpiredAndReportedInactive() {
                SellerPaymentPlan plan = daysPlan(7, TODAY.minusDays(7));
                todayIs(TODAY);
                when(sellerPaymentPlanRepository.findByEnvIdAndBuyerUsername("env-1", "buyer"))
                                .thenReturn(List.of(plan));

                SellerPlanModel result = service.findPlansByEnvAndBuyer("env-1", "buyer").get(0);

                assertThat(result.getUsedDays()).isEqualTo(7);
                assertThat(result.getRemainingDays()).isZero();
                assertThat(result.isExpired()).isTrue();
                // the read surface must not keep calling an elapsed window ACTIVE
                assertThat(result.getState()).isEqualTo("INACTIVE");
        }

        @Test
        void anElapsedWindowIsNoLongerThePlanForToday() {
                SellerPaymentPlan plan = daysPlan(7, TODAY.minusDays(7));
                todayIs(TODAY);
                when(sellerPaymentPlanRepository.findByEnvIdAndBuyerUsername("env-1", "buyer"))
                                .thenReturn(List.of(plan));

                assertThat(service.findByEnvAndBuyer("env-1", "buyer")).isNull();
        }

        @Test
        void aNewDaysPlanContinuesAfterTheLatestStillValidPlan() {
                SaleEnvironment env = new SaleEnvironment();
                env.setEnvId("env-1");
                todayIs(TODAY);
                when(saleEnvironmentRepository.findById("env-1")).thenReturn(Optional.of(env));
                // still running: TODAY-2 .. TODAY+4
                when(sellerPaymentPlanRepository.findByEnvIdAndBuyerUsername("env-1", "buyer"))
                                .thenReturn(List.of(daysPlan(7, TODAY.minusDays(2))));
                when(sellerPaymentPlanRepository.save(any(SellerPaymentPlan.class)))
                                .thenAnswer(invocation -> invocation.getArgument(0));

                SellerPlanModel result = service.createPlan("env-1", "seller", "Buyer", "buyer", null,
                                7, new BigDecimal("15000"), SellerPaymentPlan.QUOTA_DAYS);

                // no overlap: the day after the running package ends
                assertThat(result.getValidFrom()).isEqualTo(TODAY.plusDays(5).toString());
                assertThat(result.getValidUntil()).isEqualTo(TODAY.plusDays(11).toString());
        }

        @Test
        void theLatestEndDateWinsWhenSeveralPlansAreStillValid() {
                SaleEnvironment env = new SaleEnvironment();
                env.setEnvId("env-1");
                todayIs(TODAY);
                when(saleEnvironmentRepository.findById("env-1")).thenReturn(Optional.of(env));
                when(sellerPaymentPlanRepository.findByEnvIdAndBuyerUsername("env-1", "buyer"))
                                .thenReturn(List.of(daysPlan(7, TODAY.minusDays(2)), daysPlan(7, TODAY.plusDays(3))));
                when(sellerPaymentPlanRepository.save(any(SellerPaymentPlan.class)))
                                .thenAnswer(invocation -> invocation.getArgument(0));

                SellerPlanModel result = service.createPlan("env-1", "seller", "Buyer", "buyer", null,
                                7, new BigDecimal("15000"), SellerPaymentPlan.QUOTA_DAYS);

                // second plan runs TODAY+3 .. TODAY+9, so the new one starts TODAY+10
                assertThat(result.getValidFrom()).isEqualTo(TODAY.plusDays(10).toString());
        }

        @Test
        void anExpiredHistoryStartsTheNewWindowToday() {
                SaleEnvironment env = new SaleEnvironment();
                env.setEnvId("env-1");
                todayIs(TODAY);
                when(saleEnvironmentRepository.findById("env-1")).thenReturn(Optional.of(env));
                // ended TODAY-4, so nothing is left to continue
                when(sellerPaymentPlanRepository.findByEnvIdAndBuyerUsername("env-1", "buyer"))
                                .thenReturn(List.of(daysPlan(7, TODAY.minusDays(10))));
                when(sellerPaymentPlanRepository.save(any(SellerPaymentPlan.class)))
                                .thenAnswer(invocation -> invocation.getArgument(0));

                SellerPlanModel result = service.createPlan("env-1", "seller", "Buyer", "buyer", null,
                                7, new BigDecimal("15000"), SellerPaymentPlan.QUOTA_DAYS);

                assertThat(result.getValidFrom()).isEqualTo(TODAY.toString());
                assertThat(result.getValidUntil()).isEqualTo(TODAY.plusDays(6).toString());
        }

        @Test
        void aNewBookingsPlanIsNeverShiftedAndKeepsNoWindow() {
                SaleEnvironment env = new SaleEnvironment();
                env.setEnvId("env-1");
                todayIs(TODAY);
                when(saleEnvironmentRepository.findById("env-1")).thenReturn(Optional.of(env));
                when(sellerPaymentPlanRepository.save(any(SellerPaymentPlan.class)))
                                .thenAnswer(invocation -> invocation.getArgument(0));

                SellerPlanModel result = service.createPlan("env-1", "seller", "Buyer", "buyer", null,
                                7, new BigDecimal("15000"), SellerPaymentPlan.QUOTA_BOOKINGS);

                assertThat(result.getValidFrom()).isNull();
                assertThat(result.getValidUntil()).isNull();
                assertThat(result.isExpired()).isFalse();
        }

        @Test
        void thePlanWhoseWindowCoversTheDateIsChosen() {
                SellerPaymentPlan expired = daysPlan(7, TODAY.minusDays(10));
                SellerPaymentPlan running = daysPlan(7, TODAY.minusDays(2));
                todayIs(TODAY);
                when(sellerPaymentPlanRepository.findByEnvIdAndBuyerUsername("env-1", "buyer"))
                                .thenReturn(List.of(expired, running));

                assertThat(service.findPlanForDate("env-1", "buyer", TODAY).getValidFrom())
                                .isEqualTo(TODAY.minusDays(2).toString());
                // no window reaches that far ahead
                assertThat(service.findPlanForDate("env-1", "buyer", TODAY.plusDays(30))).isNull();
        }

        @Test
        void bookingOnTheLastValidDayDoesNotChargeAnExtraDay() {
                SellerPaymentPlan plan = daysPlan(7, TODAY.minusDays(6));
                todayIs(TODAY);
                when(sellerPaymentPlanRepository.findBySellerPlanCodeForUpdate("plan-1"))
                                .thenReturn(Optional.of(plan));

                service.consumeQuota("plan-1", false, TODAY);

                assertThat(plan.getUsedDays()).isZero();
                assertThat(plan.getUsedBookings()).isEqualTo(1);
                verify(sellerPaymentPlanRepository).save(plan);
        }

        @Test
        void aDaysPlanRefusesAClassAfterItsEndDate() {
                SellerPaymentPlan plan = daysPlan(7, TODAY);
                todayIs(TODAY);
                when(sellerPaymentPlanRepository.findBySellerPlanCodeForUpdate("plan-1"))
                                .thenReturn(Optional.of(plan));

                assertThatThrownBy(() -> service.consumeQuota("plan-1", false, TODAY.plusDays(7)))
                                .isInstanceOf(ApplicationException.class)
                                .hasMessageContaining("ended on 2026-12-04");
                verify(sellerPaymentPlanRepository, never()).save(any());
        }

        @Test
        void aDaysPlanRefusesAClassBeforeItsStartDate() {
                SellerPaymentPlan plan = daysPlan(7, TODAY.plusDays(1));
                todayIs(TODAY);
                when(sellerPaymentPlanRepository.findBySellerPlanCodeForUpdate("plan-1"))
                                .thenReturn(Optional.of(plan));

                assertThatThrownBy(() -> service.consumeQuota("plan-1", false, TODAY))
                                .isInstanceOf(ApplicationException.class)
                                .hasMessageContaining("not valid until 2026-11-29");
                verify(sellerPaymentPlanRepository, never()).save(any());
        }

        @Test
        void cancellingADaysPlanBookingNeverRestoresElapsedTime() {
                SellerPaymentPlan plan = plan(SellerPaymentPlan.QUOTA_DAYS, 7, 2, 1,
                                TODAY.minusDays(2), TODAY.plusDays(4));
                when(sellerPaymentPlanRepository.findById(7L)).thenReturn(Optional.of(plan));

                service.refundQuota(7L, true);

                assertThat(plan.getUsedDays()).isEqualTo(2);
                assertThat(plan.getUsedBookings()).isZero();
        }

        @Test
        void aBookingsPlanStillConsumesOneUnitPerBooking() {
                SellerPaymentPlan plan = plan(SellerPaymentPlan.QUOTA_BOOKINGS, 3, 0, 1, null, null);
                todayIs(TODAY);
                when(sellerPaymentPlanRepository.findBySellerPlanCodeForUpdate("plan-1"))
                                .thenReturn(Optional.of(plan));

                service.consumeQuota("plan-1", true, TODAY);

                assertThat(plan.getUsedDays()).isEqualTo(1);
                assertThat(plan.getUsedBookings()).isEqualTo(2);
        }

        @Test
        void aBookingsPlanStillRunsOutPerBookingOnTheSameDate() {
                SellerPaymentPlan plan = plan(SellerPaymentPlan.QUOTA_BOOKINGS, 3, 1, 3, null, null);
                todayIs(TODAY);
                when(sellerPaymentPlanRepository.findBySellerPlanCodeForUpdate("plan-1"))
                                .thenReturn(Optional.of(plan));

                assertThatThrownBy(() -> service.consumeQuota("plan-1", false, TODAY))
                                .isInstanceOf(ApplicationException.class)
                                .hasMessageContaining("no bookings left (3/3)");
        }

        @Test
        void cancellingTheLastBookingsPlanDateStillReturnsItsInformationalDay() {
                SellerPaymentPlan plan = plan(SellerPaymentPlan.QUOTA_BOOKINGS, 7, 2, 3, null, null);
                when(sellerPaymentPlanRepository.findById(7L)).thenReturn(Optional.of(plan));

                service.refundQuota(7L, true);

                assertThat(plan.getUsedDays()).isEqualTo(1);
                assertThat(plan.getUsedBookings()).isEqualTo(2);
        }

        @Test
        void modelReportsRemainingInTheUnitThePlanCounts() {
                SellerPaymentPlan days = daysPlan(7, TODAY.minusDays(2));
                SellerPaymentPlan bookings = plan(SellerPaymentPlan.QUOTA_BOOKINGS, 7, 2, 5, null, null);
                todayIs(TODAY);
                when(sellerPaymentPlanRepository.findByEnvIdAndBuyerUsername("env-1", "buyer"))
                                .thenReturn(List.of(days, bookings));

                List<SellerPlanModel> models = service.findPlansByEnvAndBuyer("env-1", "buyer");
                SellerPlanModel daysModel = models.get(0);
                SellerPlanModel bookingsModel = models.get(1);

                assertThat(daysModel.getRemainingDays()).isEqualTo(5);
                assertThat(bookingsModel.getRemainingDays()).isEqualTo(2);
                assertThat(daysModel.getUsedBookings()).isZero();
        }

        @Test
        void extendingADaysPlanKeepsItsOriginalStartDate() {
                SellerPaymentPlan plan = daysPlan(7, TODAY.minusDays(2));
                todayIs(TODAY);
                when(sellerPaymentPlanRepository.findBySellerPlanCode("plan-1")).thenReturn(Optional.of(plan));
                when(sellerPaymentPlanRepository.save(any(SellerPaymentPlan.class)))
                                .thenAnswer(invocation -> invocation.getArgument(0));

                SellerPlanModel result = service.updatePlan("plan-1", 10, null, null, null,
                                SellerPaymentPlan.QUOTA_DAYS);

                assertThat(result.getValidFrom()).isEqualTo("2026-11-26");
                assertThat(result.getValidUntil()).isEqualTo("2026-12-05");
                assertThat(result.getRemainingDays()).isEqualTo(8);
        }

        @Test
        void unitCannotChangeOnceCalendarTimeHasElapsedEvenWithoutBookings() {
                SellerPaymentPlan plan = daysPlan(7, TODAY.minusDays(1));
                todayIs(TODAY);
                when(sellerPaymentPlanRepository.findBySellerPlanCode("plan-1")).thenReturn(Optional.of(plan));

                assertThatThrownBy(() -> service.updatePlan("plan-1", 7, null, null, null,
                                SellerPaymentPlan.QUOTA_BOOKINGS))
                                .isInstanceOf(ApplicationException.class)
                                .hasMessageContaining("unit cannot change");
        }

        @Test
        void aDaysPlanUnitIsLockedFromItsCreationDate() {
                SellerPaymentPlan plan = daysPlan(7, TODAY);
                todayIs(TODAY);
                when(sellerPaymentPlanRepository.findBySellerPlanCode("plan-1")).thenReturn(Optional.of(plan));

                assertThatThrownBy(() -> service.updatePlan("plan-1", 7, null, null, null,
                                SellerPaymentPlan.QUOTA_BOOKINGS))
                                .isInstanceOf(ApplicationException.class)
                                .hasMessageContaining("unit cannot change");
        }

        @Test
        void switchingAnUnusedBookingsPlanToDaysStartsItsWindowToday() {
                SellerPaymentPlan plan = plan(SellerPaymentPlan.QUOTA_BOOKINGS, 7, 0, 0, null, null);
                todayIs(TODAY);
                when(sellerPaymentPlanRepository.findBySellerPlanCode("plan-1")).thenReturn(Optional.of(plan));
                when(sellerPaymentPlanRepository.save(any(SellerPaymentPlan.class)))
                                .thenAnswer(invocation -> invocation.getArgument(0));

                SellerPlanModel result = service.updatePlan("plan-1", 7, null, null, null,
                                SellerPaymentPlan.QUOTA_DAYS);

                assertThat(result.getQuotaType()).isEqualTo(SellerPaymentPlan.QUOTA_DAYS);
                assertThat(result.getValidFrom()).isEqualTo("2026-11-28");
                assertThat(result.getValidUntil()).isEqualTo("2026-12-04");
        }
}
