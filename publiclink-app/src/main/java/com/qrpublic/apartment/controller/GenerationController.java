package com.qrpublic.apartment.controller;

import com.qrpublic.apartment.exception.ApplicationException;
import com.qrpublic.apartment.saleenv.request.CreateEnvironmentRequest;
import com.qrpublic.apartment.saleenv.request.CreateRequestIdRequest;
import com.qrpublic.apartment.saleenv.response.CreateEnvironmentResponse;
import com.qrpublic.apartment.saleenv.response.CreateRequestIdResponse;
import com.qrpublic.apartment.service.AdminService;
import com.qrpublic.apartment.service.RequestService;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@Slf4j
@RestController
@RequestMapping("/api/generator")
public class GenerationController {

    @Autowired
    RequestService requestService;

    @Autowired
    AdminService adminService;

    /**
     * 2026 - create sale environment with public link
     * Exceptions are handled by GlobalExceptionHandler
     */
    @PostMapping("/createSaleEnvironment")
    public Mono<ResponseEntity<CreateEnvironmentResponse>> generatePublicLink(
            @Valid @RequestBody CreateEnvironmentRequest request) {
        log.info("Received request to create sale environment");
        return adminService.createSaleEnvironment(request)
                .map(response -> {
                    log.info("Sale environment created successfully");
                    return response;
                });
    }

    /**
     * Generate a new request ID
     * Exceptions are handled by GlobalExceptionHandler
     * <p>
     * The creator is the gateway-forwarded X-User-ID, never a body field: this path
     * requires a JWT at the gateway, so the header is the authenticated caller -
     * the
     * admin generating a link for a seller, or the seller on the self-service path.
     */
    @PostMapping("/generateRequestId")
    public Mono<ResponseEntity<CreateRequestIdResponse>> generateRequestId(
            @RequestHeader(value = "X-User-ID", defaultValue = "") String createdByUsername,
            @RequestBody CreateRequestIdRequest request) {
        log.info("Received request to generate request ID, created by [{}]", createdByUsername);

        return requestService.generateRequestId(request, createdByUsername)
                .map(ResponseEntity::ok)
                .doOnError(throwable -> {
                    log.error("Error generating request ID", throwable);
                    throw new ApplicationException("Error generating request ID", 500);
                });
    }

}
