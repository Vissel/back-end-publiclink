package com.qrpublic.apartment.apiGateway.authentication;

import com.qrpublic.apartment.apiGateway.authentication.request.BasicLoginRequest;
import com.qrpublic.apartment.apiGateway.authentication.request.ChangePasswordRequest;
import com.qrpublic.apartment.apiGateway.authentication.request.RefreshTokenRequest;
import com.qrpublic.apartment.apiGateway.authentication.response.BasicLoginResponse;
import com.qrpublic.apartment.apiGateway.authentication.response.ChangePasswordResponse;
import com.qrpublic.apartment.apiGateway.authentication.response.RefreshTokenResponse;
import com.qrpublic.apartment.apiGateway.exception.BusinessException;
import com.qrpublic.apartment.apiGateway.exception.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Mono;

@Slf4j
@RestController
@RequestMapping("/api/v1/auth")
public class AuthenticationController {
    @Autowired
    AuthenticationService authenticationService;

    @Value("${rsa-pubkey.path}")
    private String publicKeyPath;

    /**
     * The browser encrypts every password with this key, so an unreadable key
     * file breaks login AND registration. It used to be swallowed into a 204
     * with an empty body, which the client read as "no key" and reported as a
     * vague encryption failure; now the cause is logged with the path and the
     * caller gets a 503 it can show.
     */
    @GetMapping("/public-key")
    public ResponseEntity<ByteArrayResource> getPublicKey() {
        try {
            return ResponseEntity.ok(authenticationService.getPublicKey());
        } catch (Exception e) {
            log.error("Cannot read the RSA public key from [{}] (rsa-pubkey.path / RSA_PUBKEY_PATH). "
                    + "Login and registration cannot encrypt passwords until this file exists.",
                    publicKeyPath, e);
            throw new BusinessException(ErrorCode.RSA_KEY_UNAVAILABLE, e);
        }
    }

    @PostMapping("/basic")
    public Mono<ResponseEntity<BasicLoginResponse>> basicLogin(@RequestBody BasicLoginRequest request) {
        return authenticationService.basicLogin(request)
                .map(ResponseEntity::ok)
                .defaultIfEmpty(ResponseEntity.status(HttpStatus.UNAUTHORIZED).build());
    }

    /**
     * First-login forced password change: consumes the single-use ticket issued
     * by /basic and replaces the generated password with the user's own.
     *
     * @param request Change password request (ticket + RSA-encrypted password)
     * @return Success response or mapped error status
     */
    @PostMapping("/change-password")
    public Mono<ResponseEntity<ChangePasswordResponse>> changePassword(@RequestBody ChangePasswordRequest request) {
        return authenticationService.changePassword(request)
                .map(ResponseEntity::ok)
                .onErrorResume(BusinessException.class, e -> {
                    HttpStatus status = e.getErrorCode() != null
                            ? e.getErrorCode().getHttpStatus()
                            : HttpStatus.BAD_REQUEST;
                    ChangePasswordResponse body = ChangePasswordResponse.builder()
                            .changed(false)
                            .message(e.getErrorCode() != null
                                    ? e.getErrorCode().getMessage()
                                    : "Change password failed")
                            .build();
                    return Mono.just(ResponseEntity.status(status).body(body));
                })
                .onErrorResume(e -> Mono.just(ResponseEntity.status(HttpStatus.UNAUTHORIZED).build()));
    }

    /**
     * Refresh access token using refresh token
     * Banking security: Implements token rotation (one-time use refresh tokens)
     *
     * <p>
     * RefreshTokenService throws BusinessException with a precise ErrorCode
     * (INVALID_REFRESH_TOKEN → 401, ACCOUNT_DISABLED → 403, REFRESH_TOKEN_FAILED →
     * 500).
     * GlobalExceptionHandler maps them to the correct HTTP status; swallowing every
     * failure into a bare 401 made transient outages indistinguishable from expired
     * credentials, so the frontend could not tell "log in again" from "retry
     * later".
     *
     * @param request Refresh token request
     * @return New access and refresh token pair, or a classified error
     */
    @PostMapping("/refresh")
    public Mono<ResponseEntity<RefreshTokenResponse>> refreshToken(@RequestBody RefreshTokenRequest request) {
        return authenticationService.refreshAccessToken(request)
                .map(ResponseEntity::ok);
    }

    /**
     * Logout endpoint with token revocation
     * Banking security: Blacklists tokens to prevent reuse
     *
     * @param request Refresh token request
     * @return Logout success status
     */
    @PostMapping("/logout")
    public Mono<ResponseEntity<String>> logout(@RequestBody RefreshTokenRequest request) {
        return authenticationService.logout(request.getRefreshToken())
                .map(success -> {
                    if (success) {
                        return ResponseEntity.ok("Logout successful");
                    } else {
                        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("Logout failed");
                    }
                })
                .defaultIfEmpty(ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body("Logout failed"));
    }

}
