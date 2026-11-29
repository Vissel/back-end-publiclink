package com.qrpublic.apartment.service;

import com.qrpublic.apartment.adapter.authentication.request.FindUserRequest;
import com.qrpublic.apartment.adapter.template.Result;
import com.qrpublic.apartment.adapter.user.response.UserPasswordStatusResponse;
import com.qrpublic.apartment.exception.ApplicationException;
import com.qrpublic.apartment.integration.OperatedUserClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Duration;

/**
 * Reads password readiness from the account service, the only owner of the
 * password hash and must-change-password flag. The local publiclink user row's
 * authentication_method is a display/workflow cache and is not authoritative:
 * existing accounts can have a real password while that cache is stale.
 */
@Slf4j
@Service
public class AccountPasswordStatusService {

    private static final Duration REMOTE_TIMEOUT = Duration.ofSeconds(10);

    @Autowired
    private OperatedUserClient operatedUserClient;

    public boolean isPasswordSet(String username) {
        if (username == null || username.isBlank()) {
            return false;
        }
        try {
            Result<UserPasswordStatusResponse> answer = operatedUserClient
                    .passwordStatus(new FindUserRequest(username))
                    .block(REMOTE_TIMEOUT);
            if (answer == null || (answer.isSuccess() && answer.getData() == null)) {
                throw new ApplicationException("Could not read the account password status.", 502);
            }
            if (!answer.isSuccess()) {
                if (answer.getErrorCode() == 404) {
                    return false;
                }
                throw new ApplicationException("Could not read the account password status.", 502);
            }
            return answer.getData().isPasswordSet();
        } catch (ApplicationException e) {
            throw e;
        } catch (Exception e) {
            log.error("Account service unreachable while reading password status for [{}]: {}",
                    username, e.getMessage());
            throw new ApplicationException("Could not reach the account service.", 502);
        }
    }
}
