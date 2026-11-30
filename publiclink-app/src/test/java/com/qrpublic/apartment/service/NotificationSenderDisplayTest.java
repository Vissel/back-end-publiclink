package com.qrpublic.apartment.service;

import com.qrpublic.apartment.entity.Notification;
import com.qrpublic.apartment.entity.NotificationRecipient;
import com.qrpublic.apartment.entity.User;
import com.qrpublic.apartment.model.notification.NotificationDTO;
import com.qrpublic.apartment.repository.NotificationRecipientRepository;
import com.qrpublic.apartment.repository.UserRepository;
import com.qrpublic.apartment.template.model.Result;
import com.qrpublic.apartment.template.service.PublicLinkServiceTemplate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * A notification sent by staff must reach the seller as "Administrator" (the
 * bell
 * renders its localized label when no name comes back), not as the admin's real
 * name — the deployment stores thachnn as "Nguyen Ngoc Thach", type Admin.
 * A seller or buyer who genuinely sends one keeps their own identity: payment
 * and
 * booking notifications come from them, not from staff.
 */
@ExtendWith(MockitoExtension.class)
class NotificationSenderDisplayTest {

    private static final String SELLER = "micro01";

    @Mock
    private NotificationRecipientRepository recipientRepository;
    @Mock
    private UserRepository userRepository;

    private NotificationService service;

    @BeforeEach
    void wireCollaborators() {
        service = new NotificationService();
        ReflectionTestUtils.setField(service, "recipientRepository", recipientRepository);
        ReflectionTestUtils.setField(service, "userRepository", userRepository);
        // The real template just runs the callback; mocking it would bypass the
        // mapping this test is about.
        ReflectionTestUtils.setField(service, "publicLinkServiceTemplate", new PublicLinkServiceTemplate());
    }

    @Test
    void anAdminSenderIsNotShownUnderTheirRealName() {
        assertThat(listSenderName(user("thachnn", "Nguyen Ngoc Thach", "Admin"))).isNull();
    }

    @Test
    void theSecondAdminRoleIsGenericedRegardlessOfCasing() {
        assertThat(listSenderName(user("aTai", null, "badminton_admin"))).isNull();
    }

    /**
     * Admins are provisioned without a business row; their login must not leak
     * either.
     */
    @Test
    void aSenderWithNoBusinessRowNeverLeaksTheirLogin() {
        assertThat(listSenderName(null)).isNull();
    }

    @Test
    void aSellerSenderKeepsTheirOwnName() {
        assertThat(listSenderName(user("tunghoang", "Hoang Minh Tung", "Seller")))
                .isEqualTo("Hoang Minh Tung");
    }

    @Test
    void aBuyerSenderKeepsTheirOwnName() {
        assertThat(listSenderName(user("micro022", "Micro Twenty Two", "BUYER")))
                .isEqualTo("Micro Twenty Two");
    }

    /** A nameless seller must not be mislabelled as the administrator. */
    @Test
    void aSellerWithoutADisplayNameFallsBackToTheirLogin() {
        assertThat(listSenderName(user("micro06", "   ", "SELLER"))).isEqualTo("micro06");
    }

    @Test
    void anAdministrativeSenderAlsoWithholdsTheProfileLink() {
        User admin = user("thachnn", "Nguyen Ngoc Thach", "Admin");
        stubList(recipient(admin), admin);

        Result<List<NotificationDTO>> result = service.getNotifications(SELLER, 0, 20);

        assertThat(result.isSuccess()).isTrue();
        assertThat(result.getData().get(0).getSenderEmail()).isEmpty();
    }

    @Test
    void theDetailEndpointAppliesTheSameRule() {
        User admin = user("thachnn", "Nguyen Ngoc Thach", "Admin");
        stubDetail(recipient(admin), admin);

        Result<NotificationDTO> result = service.getNotificationDetail(SELLER, 7L);

        assertThat(result.isSuccess()).isTrue();
        assertThat(result.getData().getSenderName()).isNull();
    }

    @Test
    void theDetailEndpointKeepsASellerReadable() {
        User seller = user("tunghoang", "Hoang Minh Tung", "SELLER");
        stubDetail(recipient(seller), seller);

        assertThat(service.getNotificationDetail(SELLER, 7L).getData().getSenderName())
                .isEqualTo("Hoang Minh Tung");
    }

    private String listSenderName(User senderRow) {
        stubList(recipient(senderRow), senderRow);

        Result<List<NotificationDTO>> result = service.getNotifications(SELLER, 0, 20);

        assertThat(result.isSuccess()).isTrue();
        return result.getData().get(0).getSenderName();
    }

    private void stubList(NotificationRecipient recipient, User senderRow) {
        when(recipientRepository.findBySellerUsername(eq(SELLER), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(recipient)));
        stubSenderLookup(senderRow);
    }

    private void stubDetail(NotificationRecipient recipient, User senderRow) {
        when(recipientRepository.findBySellerUsernameAndNotificationId(SELLER, 7L))
                .thenReturn(Optional.of(recipient));
        stubSenderLookup(senderRow);
    }

    private void stubSenderLookup(User senderRow) {
        when(userRepository.findByUserNames(anyList()))
                .thenReturn(senderRow == null ? List.of() : List.of(senderRow));
    }

    private NotificationRecipient recipient(User senderRow) {
        Notification notification = new Notification();
        notification.setId(7L);
        notification.setTitle("Plan activated");
        notification.setMessage("Your plan is active.");
        notification.setTargetType("SELLER");
        // Without a row the sender is an account the business table does not know.
        notification.setCreatedBy(senderRow != null ? senderRow.getUserName() : "stafflogin");

        NotificationRecipient recipient = new NotificationRecipient();
        recipient.setNotification(notification);
        recipient.setSellerUsername(SELLER);
        // Pre-read so the detail flow never reaches its save.
        recipient.setRead(true);
        return recipient;
    }

    private static User user(String userName, String name, String type) {
        User user = new User();
        user.setUserName(userName);
        user.setName(name);
        user.setType(type);
        user.setLink("https://facebook.com/" + userName);
        return user;
    }
}
