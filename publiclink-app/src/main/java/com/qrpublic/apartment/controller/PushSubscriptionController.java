package com.qrpublic.apartment.controller;

import com.qrpublic.apartment.constant.HeaderConstant;
import com.qrpublic.apartment.model.push.VapidPublicKeyResponse;
import com.qrpublic.apartment.requestmodel.PushSubscribeRequest;
import com.qrpublic.apartment.requestmodel.PushUnsubscribeRequest;
import com.qrpublic.apartment.service.NotificationPushService;
import com.qrpublic.apartment.template.ResponseEntityConvertor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/**
 * Browser push registration for the notification bell.
 * <p>
 * Sits next to the notification reads under {@code /api/v1/seller} so it rides
 * the gateway's authenticated catch-all: no new security rule, and the identity
 * arrives as the gateway-forwarded {@code X-User-ID} rather than as anything
 * the
 * browser could choose.
 */
@Slf4j
@RestController
@RequestMapping("/api/v1/seller/push")
public class PushSubscriptionController {

    @Autowired
    private NotificationPushService notificationPushService;

    /**
     * The VAPID public key the browser must subscribe with. Reports
     * {@code configured: false} instead of failing when the server has no key
     * pair, so the frontend can say "not configured" rather than "unsupported".
     */
    @GetMapping("/vapid-public-key")
    public Mono<ResponseEntity<VapidPublicKeyResponse>> vapidPublicKey() {
        return Mono.fromCallable(notificationPushService::vapidPublicKey)
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
    }

    @PostMapping("/subscribe")
    public Mono<ResponseEntity<Void>> subscribe(
            @RequestBody PushSubscribeRequest request,
            @RequestHeader(value = HeaderConstant.USER_ID_HEADER, defaultValue = "") String username) {
        return Mono.fromCallable(() -> notificationPushService.subscribe(request, username))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
    }

    @PostMapping("/unsubscribe")
    public Mono<ResponseEntity<Void>> unsubscribe(@RequestBody PushUnsubscribeRequest request) {
        return Mono.fromCallable(() -> notificationPushService.unsubscribe(
                request == null ? null : request.getEndpoint()))
                .subscribeOn(Schedulers.boundedElastic())
                .flatMap(ResponseEntityConvertor::convertToMonoResponseEntity);
    }
}
