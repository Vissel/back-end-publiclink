package com.qrpublic.apartment.core.service;

import com.qrpublic.apartment.domain.push.NotificationPushDomain;
import com.qrpublic.apartment.entity.Notification;
import com.qrpublic.apartment.entity.NotificationRecipient;
import com.qrpublic.apartment.repository.NotificationRecipientRepository;
import com.qrpublic.apartment.repository.NotificationRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.List;

/**
 * Core layer wrapper of the notification tables. Reused by the payment flow to
 * inform admins (recipients are stored per username, exactly like sellers).
 * <p>
 * Writing the row and pushing it to the recipients' browsers are one operation
 * from the caller's point of view, which is why the push fan-out hangs off
 * here rather than off each producing domain service: every notification type
 * gets out-of-tab delivery without any of them knowing push exists.
 */
@Slf4j
@Service
public class CoreNotificationService {

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private NotificationRecipientRepository recipientRepository;

    @Autowired
    private NotificationPushDomain notificationPushDomain;

    @Transactional
    public void notifyUsernames(List<String> usernames, String title, String message,
            String targetType, String createdBy) {
        notifyUsernames(usernames, title, message, targetType, createdBy, null, null);
    }

    /**
     * Same as above, but the notification also points at the record it talks
     * about (e.g. referenceType PAYMENT + the payment code), so the admin
     * console can render that record and act on it from the notification.
     */
    @Transactional
    public void notifyUsernames(List<String> usernames, String title, String message,
            String targetType, String createdBy, String referenceType, String referenceCode) {
        if (usernames == null || usernames.isEmpty()) {
            log.warn("No notification recipient for title [{}], skipping", title);
            return;
        }

        Notification notification = new Notification();
        notification.setTitle(title);
        notification.setMessage(message);
        notification.setTargetType(targetType);
        notification.setCreatedBy(createdBy);
        notification.setReferenceType(referenceType);
        notification.setReferenceCode(referenceCode);
        Notification saved = notificationRepository.save(notification);

        List<NotificationRecipient> recipients = new ArrayList<>();
        for (String username : usernames) {
            NotificationRecipient recipient = new NotificationRecipient();
            recipient.setNotification(saved);
            recipient.setSellerUsername(username);
            recipient.setRead(false);
            recipients.add(recipient);
        }
        recipientRepository.saveAll(recipients);
        log.info("Notification [{}] ({}) delivered to {} recipient(s)", saved.getId(), targetType, recipients.size());
        pushAfterCommit(usernames, saved);
    }

    /**
     * Hands the notification to the browsers that subscribed for push, but only
     * once this transaction has committed.
     * <p>
     * Two reasons the timing matters. Pushing inside the transaction would
     * announce a notification that a later rollback erases, and the recipient
     * would open the app to a bell that shows nothing. And the fan-out must not
     * run on this thread at all: a push service can take seconds per browser,
     * which would hold a database transaction open for the duration.
     * <p>
     * Note for whoever edits this: {@code afterCommit} still runs with the
     * committed transaction's resources bound to the thread, so any data access
     * performed directly here would silently join a transaction that is never
     * committed again. That is safe only because
     * {@link com.qrpublic.apartment.domain.push.NotificationPushDomain#notifyRecipients}
     * does no database work itself and immediately hands the fan-out to a
     * boundedElastic thread, where {@code CorePushService} opens a transaction
     * of its own. Making that call synchronous would break it.
     * <p>
     * Outside a transaction (a caller that is not transactional) it fires
     * straight away, because there is then nothing left to roll back.
     */
    private void pushAfterCommit(List<String> usernames, Notification saved) {
        if (!notificationPushDomain.isConfigured()) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    notificationPushDomain.notifyRecipients(usernames, saved.getTitle(),
                            saved.getMessage(), saved.getId());
                }
            });
            return;
        }
        notificationPushDomain.notifyRecipients(usernames, saved.getTitle(), saved.getMessage(), saved.getId());
    }
}
