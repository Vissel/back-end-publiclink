package com.qrpublic.apartment.user.service;

import com.qrpublic.apartment.adapter.user.request.AccountListRequest;
import com.qrpublic.apartment.user.entity.UserEntity;
import com.qrpublic.apartment.user.repository.UserEntityRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The picker's literal contains must neutralise the LIKE wildcards while the
 * admin screen keeps them. Both go through the same query, so the difference is
 * entirely in how {@code AccountManageService} builds the pattern.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AccountManageServiceLiteralSearchTest {

    @Mock
    private UserEntityRepository userEntityRepository;
    @Mock
    private AccountRoleService accountRoleService;

    private AccountManageService service() {
        AccountManageService svc = new AccountManageService(mock(PlatformTransactionManager.class));
        org.springframework.test.util.ReflectionTestUtils.setField(svc, "userEntityRepository", userEntityRepository);
        org.springframework.test.util.ReflectionTestUtils.setField(svc, "accountRoleService", accountRoleService);
        return svc;
    }

    private void emptyResult() {
        Page<UserEntity> page = new PageImpl<>(List.of());
        when(userEntityRepository.searchAccounts(any(), any(), any(), any(), any(), any(Pageable.class)))
                .thenReturn(page);
        when(accountRoleService.grantsOf(anyCollection())).thenReturn(List.of());
    }

    private String capturedUsernamePattern() {
        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(userEntityRepository).searchAccounts(captor.capture(), any(), any(), any(), any(),
                any(Pageable.class));
        return captor.getValue();
    }

    @Test
    void literalSearchEscapesWildcardsAndTheEscapeCharacter() {
        emptyResult();
        AccountListRequest req = new AccountListRequest();
        req.setName("50%_off!");
        req.setLiteralSearch(true);

        service().list(req);

        ArgumentCaptor<String> nameCaptor = ArgumentCaptor.forClass(String.class);
        verify(userEntityRepository).searchAccounts(any(), nameCaptor.capture(), any(), any(), any(),
                any(Pageable.class));
        // % _ ! each doubled with the '!' escape; wrapped in wildcards for contains
        assertThat(nameCaptor.getValue()).isEqualTo("%50!%!_off!!%");
    }

    @Test
    void wildcardSearchKeepsPercentAsAnOperator() {
        emptyResult();
        AccountListRequest req = new AccountListRequest();
        req.setUsername("nguyen%");
        req.setLiteralSearch(false);

        service().list(req);

        // only the escape character itself is doubled; the input's own % stays a
        // live wildcard, so "nguyen%" becomes % + nguyen% + % exactly as before
        assertThat(capturedUsernamePattern()).isEqualTo("%nguyen%%");
    }

    @Test
    void blankTextProducesNoPatternAndNoFilter() {
        emptyResult();
        AccountListRequest req = new AccountListRequest();
        req.setUsername("   ");
        req.setLiteralSearch(true);

        service().list(req);

        assertThat(capturedUsernamePattern()).isNull();
    }
}
