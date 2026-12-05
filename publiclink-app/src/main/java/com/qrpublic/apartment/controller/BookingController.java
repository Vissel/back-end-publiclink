package com.qrpublic.apartment.controller;

import com.qrpublic.apartment.booking.request.BookingGroupItemsRequest;
import com.qrpublic.apartment.booking.request.BookingHistoryRequest;
import com.qrpublic.apartment.booking.request.BookingListRequest;
import com.qrpublic.apartment.booking.response.BookingListResponse;
import com.qrpublic.apartment.constant.HeaderConstant;
import com.qrpublic.apartment.service.BookingReadService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Unified booking/order read surface shared by yoga, badminton and standard
 * product pages, plus the home page history. Authorization and identity are
 * derived server-side: the page token scopes the environment, and the caller's
 * username comes only from the gateway-forwarded header, so no client can ask
 * for another buyer's rows.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/bookings")
public class BookingController {

        @Autowired
        private BookingReadService bookingReadService;

        /** Product page list: owner sees buyer groups, a signed-in buyer sees self. */
        @PostMapping("/product")
        public Mono<BookingListResponse> product(
                        @RequestBody BookingListRequest request,
                        @RequestHeader(value = HeaderConstant.USER_ID_HEADER, defaultValue = "") String caller) {
                return Mono.fromCallable(() -> bookingReadService.productList(request, caller))
                                .subscribeOn(Schedulers.boundedElastic());
        }

        /** Seller drill-down into one buyer group. */
        @PostMapping("/product/items")
        public Mono<BookingListResponse> groupItems(
                        @RequestBody BookingGroupItemsRequest request,
                        @RequestHeader(value = HeaderConstant.USER_ID_HEADER, defaultValue = "") String caller) {
                return Mono.fromCallable(() -> bookingReadService.groupItems(request, caller))
                                .subscribeOn(Schedulers.boundedElastic());
        }

        /** The caller's own purchases across every product, for the home page. */
        @PostMapping("/history")
        public Mono<BookingListResponse> history(
                        @RequestBody BookingHistoryRequest request,
                        @RequestHeader(value = HeaderConstant.USER_ID_HEADER, defaultValue = "") String caller) {
                return Mono.fromCallable(() -> bookingReadService.history(request, caller))
                                .subscribeOn(Schedulers.boundedElastic());
        }
}
