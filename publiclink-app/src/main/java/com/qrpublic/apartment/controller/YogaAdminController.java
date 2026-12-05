package com.qrpublic.apartment.controller;

import com.qrpublic.apartment.core.model.SellerPlanModel;
import com.qrpublic.apartment.core.model.YogaBookingModel;
import com.qrpublic.apartment.core.model.YogaClassCopyModel;
import com.qrpublic.apartment.core.model.YogaClassModel;
import com.qrpublic.apartment.service.YogaSellerService;
import com.qrpublic.apartment.template.ResponseEntityConvertor;
import com.qrpublic.apartment.yoga.request.YogaBookingPaymentRequest;
import com.qrpublic.apartment.yoga.request.YogaBookingToggleRequest;
import com.qrpublic.apartment.yoga.request.YogaClassCopyRequest;
import com.qrpublic.apartment.yoga.request.YogaClassUpsertRequest;
import com.qrpublic.apartment.yoga.response.YogaResultResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.List;

/**
 * Admin mirror of the seller yoga console: class authoring, the per-class copy
 * and the booking decisions. The gateway restricts this namespace to the admin
 * role; ownership of the target environment is resolved server-side from the
 * link token, so no seller identity header is involved.
 */
@Slf4j
@RestController
@RequestMapping("/admin/v1/yoga")
public class YogaAdminController {
        @Autowired
        private YogaSellerService yogaSellerService;

        @GetMapping("/class/list")
        public Mono<ResponseEntity<List<YogaClassModel>>> listClasses(@RequestParam String token) {
                return Mono.fromCallable(() -> yogaSellerService.listClassesForAdmin(token))
                                .subscribeOn(Schedulers.boundedElastic())
                                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
        }

        @PostMapping("/class/upsert")
        public Mono<ResponseEntity<YogaResultResponse<YogaClassModel>>> upsertClass(
                        @RequestBody YogaClassUpsertRequest request) {
                return Mono.fromCallable(() -> yogaSellerService.upsertClassForAdmin(request))
                                .subscribeOn(Schedulers.boundedElastic())
                                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
        }

        @PostMapping("/class/copy")
        public Mono<ResponseEntity<YogaResultResponse<YogaClassCopyModel>>> copyClass(
                        @RequestBody YogaClassCopyRequest request) {
                return Mono.fromCallable(() -> yogaSellerService.copyClassForAdmin(request))
                                .subscribeOn(Schedulers.boundedElastic())
                                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
        }

        @PostMapping("/class/delete")
        public Mono<ResponseEntity<Void>> deleteClass(
                        @RequestParam String token,
                        @RequestParam String classCode) {
                return Mono.fromCallable(() -> yogaSellerService.deleteClassForAdmin(token, classCode))
                                .subscribeOn(Schedulers.boundedElastic())
                                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
        }

        @GetMapping("/plan/list")
        public Mono<ResponseEntity<List<SellerPlanModel>>> listPlans(@RequestParam String token) {
                return Mono.fromCallable(() -> yogaSellerService.listPlansForAdmin(token))
                                .subscribeOn(Schedulers.boundedElastic())
                                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
        }

        @PostMapping("/booking/toggle")
        public Mono<ResponseEntity<YogaResultResponse<YogaBookingModel>>> toggleBooking(
                        @RequestBody YogaBookingToggleRequest request) {
                return Mono.fromCallable(() -> yogaSellerService.toggleBookingForAdmin(request))
                                .subscribeOn(Schedulers.boundedElastic())
                                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
        }

        @PostMapping("/booking/payment")
        public Mono<ResponseEntity<YogaResultResponse<YogaBookingModel>>> setBookingPayment(
                        @RequestBody YogaBookingPaymentRequest request) {
                return Mono.fromCallable(() -> yogaSellerService.setPaymentForAdmin(request))
                                .subscribeOn(Schedulers.boundedElastic())
                                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
        }
}
