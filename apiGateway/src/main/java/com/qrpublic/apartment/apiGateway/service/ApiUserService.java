
package com.qrpublic.apartment.apiGateway.service;

import com.qrpublic.apartment.adapter.authentication.request.FindUserRequest;
import com.qrpublic.apartment.adapter.authentication.response.FindUserResponse;
import com.qrpublic.apartment.apiGateway.integration.UserClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.ReactiveUserDetailsService;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.util.Assert;
import reactor.core.publisher.Mono;

import java.util.List;

@Slf4j
@Service
public class ApiUserService implements ReactiveUserDetailsService {

    private static final String INVALID_USERNAME_MSG = "Username cannot be null or empty";
    private static final String INVALID_USER_DATA_MSG = "Invalid user data received";
    private static final String USER_MISMATCH_MSG = "Retrieved username %s does not match requested username: %s";

    @Autowired
    UserClient userClient;

    @Override
    public Mono<UserDetails> findByUsername(String username) {
        try {
            Assert.hasText(username, INVALID_USERNAME_MSG);
        } catch (IllegalArgumentException e) {
            return Mono.error(new UsernameNotFoundException(INVALID_USERNAME_MSG, e));
        }
        return userClient.findUserByUsername(new FindUserRequest(username))
                .flatMap(response -> validateAndBuild(response, username))
                .onErrorResume(UsernameNotFoundException.class, Mono::error)
                .onErrorResume(this::handleUnexpectedError)
                .doOnError(this::logError);
    }

    private Mono<UserDetails> validateAndBuild(FindUserResponse response, String requestedUsername) {
        return Mono.fromCallable(() -> {
            String retrievedUsername = response.getUserName();
            try {
                Assert.hasText(retrievedUsername, INVALID_USER_DATA_MSG);
                Assert.isTrue(retrievedUsername.equalsIgnoreCase(requestedUsername),
                        String.format(USER_MISMATCH_MSG, retrievedUsername, requestedUsername));
            } catch (IllegalArgumentException e) {
                throw new UsernameNotFoundException(e.getMessage(), e);
            }
            return buildUserDetails(response);
        });
    }

    private UserDetails buildUserDetails(FindUserResponse response) {
        List<String> roles = resolveRoles(response);
        if (roles.isEmpty()) {
            // Without an authority every role-restricted route answers 401 and the
            // JWT carries nothing, so this account could sign in and then do
            // nothing. Failing here is the honest answer, and it is what already
            // happened when the single role value was null.
            throw new UsernameNotFoundException(
                    "Account %s has no role assigned".formatted(response.getUserName()));
        }
        List<SimpleGrantedAuthority> authorities = roles.stream()
                .map(SimpleGrantedAuthority::new)
                .toList();
        log.info("Successfully built UserDetails for: {} | Roles: {}", response.getUserName(), roles);
        return org.springframework.security.core.userdetails.User
                .withUsername(response.getUserName())
                .password(response.getEncodedPassword())
                .authorities(authorities)
                // is_active was recorded but never enforced: an account an admin
                // deactivated could still authenticate. A disabled UserDetails makes
                // the reactive manager raise DisabledException before any token is
                // minted, and the null case stays usable because every existing writer
                // treats an unset flag as active.
                .disabled(Boolean.FALSE.equals(response.getActive()))
                .build();
    }

    /**
     * The account's authorities, primary role first.
     *
     * <p>
     * Falls back to the single legacy {@code role} when the account service did not
     * send a list, so a gateway built before multi-role still authenticates against
     * a user service built after it (and the other way round) instead of locking
     * everybody out during a staged rollout.
     */
    private List<String> resolveRoles(FindUserResponse response) {
        if (response.getRoles() != null && !response.getRoles().isEmpty()) {
            return response.getRoles().stream()
                    .filter(role -> role != null && !role.isBlank())
                    .map(String::trim)
                    .distinct()
                    .toList();
        }
        return response.getRole() == null || response.getRole().isBlank()
                ? List.of()
                : List.of(response.getRole().trim());
    }

    private Mono<UserDetails> handleUnexpectedError(Throwable error) {
        log.error("Unexpected error type: {} | Message: {}", error.getClass().getSimpleName(), error.getMessage());
        return Mono
                .error(new UsernameNotFoundException("Unable to process user request: " + error.getMessage(), error));
    }

    private void logError(Throwable error) {
        if (error instanceof UsernameNotFoundException) {
            log.debug("Username not found: {}", error.getMessage());
        } else if (error instanceof IllegalArgumentException) {
            log.warn("Invalid input: {}", error.getMessage());
        } else {
            log.error("Error during user lookup: {}", error.getMessage(), error);
        }
    }
}
