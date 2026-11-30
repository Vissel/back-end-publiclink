package com.qrpublic.apartment.controller;

import com.qrpublic.apartment.badminton.request.BadmintonBookingCodeRequest;
import com.qrpublic.apartment.badminton.request.BadmintonCourtDeleteRequest;
import com.qrpublic.apartment.badminton.request.BadmintonCourtSaveRequest;
import com.qrpublic.apartment.badminton.request.BadmintonSellerBookingsRequest;
import com.qrpublic.apartment.badminton.request.BadmintonSellerCourtsRequest;
import com.qrpublic.apartment.badminton.request.BadmintonSellerRejectRequest;
import com.qrpublic.apartment.badminton.response.BadmintonCourtResponse;
import com.qrpublic.apartment.core.model.BadmintonBookingModel;
import com.qrpublic.apartment.service.BadmintonSellerService;
import com.qrpublic.apartment.template.ResponseEntityConvertor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.List;

/**
 * Admin mirror of the seller badminton console. The gateway restricts this
 * namespace to the admin role; ownership of the target environment is resolved
 * server-side from the link token, so no seller identity header is involved.
 */
@Slf4j
@RestController
@RequestMapping("/admin/v1/badminton")
public class BadmintonAdminController {
    @Autowired
    private BadmintonSellerService badmintonSellerService;

    @PostMapping("/courts")
    public Mono<ResponseEntity<List<BadmintonCourtResponse>>> courts(
            @RequestBody BadmintonSellerCourtsRequest request) {
        return Mono.fromCallable(() -> badmintonSellerService.courtsForAdmin(request))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
    }

    @PostMapping("/courts/save")
    public Mono<ResponseEntity<BadmintonCourtResponse>> saveCourt(
            @RequestBody BadmintonCourtSaveRequest request) {
        return Mono.fromCallable(() -> badmintonSellerService.saveCourtForAdmin(request))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
    }

    @PostMapping("/courts/delete")
    public Mono<ResponseEntity<Void>> deleteCourt(
            @RequestBody BadmintonCourtDeleteRequest request) {
        return Mono.fromCallable(() -> badmintonSellerService.deleteCourtForAdmin(request))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
    }

    @PostMapping("/bookings")
    public Mono<ResponseEntity<List<BadmintonBookingModel>>> bookings(
            @RequestBody BadmintonSellerBookingsRequest request) {
        return Mono.fromCallable(() -> badmintonSellerService.bookingsForAdmin(request))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
    }

    @PostMapping("/bookings/confirm")
    public Mono<ResponseEntity<BadmintonBookingModel>> confirm(
            @RequestBody BadmintonBookingCodeRequest request) {
        return Mono.fromCallable(() -> badmintonSellerService.confirmForAdmin(request))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
    }

    @PostMapping("/bookings/reject")
    public Mono<ResponseEntity<BadmintonBookingModel>> reject(
            @RequestBody BadmintonSellerRejectRequest request) {
        return Mono.fromCallable(() -> badmintonSellerService.rejectForAdmin(request))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
    }
}
