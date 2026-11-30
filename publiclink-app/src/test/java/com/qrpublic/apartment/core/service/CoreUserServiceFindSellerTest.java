package com.qrpublic.apartment.core.service;

import com.qrpublic.apartment.entity.User;
import com.qrpublic.apartment.model.SellerDTO;
import com.qrpublic.apartment.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * A seller must resolve to their own row. The lookup used to match the
 * submitted
 * username against the display-name column, so an account whose name happened
 * to
 * equal another account's username hijacked the result - real data had
 * micro022 (a BUYER, name "micro02", empty link) answering for micro02, which
 * put
 * micro02's product under micro022.
 */
@ExtendWith(MockitoExtension.class)
class CoreUserServiceFindSellerTest {

    @Mock
    private UserRepository userRepo;
    @InjectMocks
    private CoreUserService coreUserService;

    @Test
    void usernameIsMatchedAgainstTheUsernameColumn() {
        User micro02 = user("micro02", "micro02 name", null);
        when(userRepo.findByUserName("micro02")).thenReturn(Optional.of(micro02));

        // link "" is what both generate forms send, and what used to help the
        // display-name lookup hit the colliding row.
        User found = coreUserService.findSeller(seller("micro02", "", "micro02 name"));

        assertThat(found).isSameAs(micro02);
        assertThat(found.getUserName()).isEqualTo("micro02");
    }

    /**
     * The regression guard: with a username present the name+link query must never
     * run.
     */
    @Test
    void aCollidingDisplayNameCanNeverHijackTheLookup() {
        when(userRepo.findByUserName("micro02")).thenReturn(Optional.of(user("micro02", "micro02 name", null)));

        coreUserService.findSeller(seller("micro02", "", "micro02 name"));

        verify(userRepo, never()).findByNameAndLink(any(), any());
    }

    @Test
    void anUnknownUsernameResolvesToNobodyInsteadOfSomeoneElse() {
        when(userRepo.findByUserName("micro02")).thenReturn(Optional.empty());

        assertThat(coreUserService.findSeller(seller("micro02", "", "micro02 name"))).isNull();
        verify(userRepo, never()).findByNameAndLink(any(), any());
    }

    @Test
    void theLegacyFormWithoutAUsernameMatchesOnTheNameColumn() {
        User micro02 = user("micro02", "micro02 name", "http://localprofile.com");
        when(userRepo.findByNameAndLink("micro02 name", "http://localprofile.com"))
                .thenReturn(Optional.of(micro02));

        User found = coreUserService.findSeller(seller("", "http://localprofile.com", "micro02 name"));

        assertThat(found).isSameAs(micro02);
        verify(userRepo, never()).findByUserName(any());
    }

    /** A blank name would become "name IS NULL" and match unrelated rows. */
    @Test
    void nothingToMatchOnFindsNobodyAndQueriesNothing() {
        assertThat(coreUserService.findSeller(seller("", "", ""))).isNull();
        assertThat(coreUserService.findSeller(seller(null, null, null))).isNull();
        verifyNoInteractions(userRepo);
    }

    @Test
    void surroundingWhitespaceIsNotPartOfTheIdentity() {
        when(userRepo.findByUserName("micro02")).thenReturn(Optional.of(user("micro02", "micro02 name", null)));

        assertThat(coreUserService.findSeller(seller("  micro02  ", "", null)).getUserName()).isEqualTo("micro02");
    }

    private SellerDTO seller(String username, String link, String name) {
        SellerDTO dto = new SellerDTO();
        dto.setUsername(username);
        dto.setLink(link);
        dto.setName(name);
        return dto;
    }

    private User user(String userName, String name, String link) {
        User user = new User();
        user.setUserName(userName);
        user.setName(name);
        user.setLink(link);
        return user;
    }
}
