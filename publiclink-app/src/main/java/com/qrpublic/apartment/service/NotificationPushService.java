package com.qrpublic.apartment.service;

import com.qrpublic.apartment.domain.push.NotificationPushDomain;
import com.qrpublic.apartment.model.push.VapidPublicKeyResponse;
import com.qrpublic.apartment.requestmodel.PushSubscribeRequest;
import com.qrpublic.apartment.template.model.Result;
import com.qrpublic.apartment.template.service.ProcessCallback;
import com.qrpublic.apartment.template.service.PublicLinkServiceTemplate;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.Assert;

/**
 * Subscription management for browser push.
 * <p>
 * Deliberately not role-gated. Fan-out in {@link NotificationPushDomain} only
 * ever addresses the usernames a notification was written for, so a
 * subscription can never widen what its owner sees: it just delivers their own
 * notifications to a closed tab. Gating here would duplicate the admin
 * detection that read-side display already performs, for no gain. The frontend
 * still offers the switch to administrators only, which is a UX decision rather
 * than a security boundary.
 */
@Slf4j
@Service
public class NotificationPushService {

    @Autowired
    private NotificationPushDomain notificationPushDomain;

    @Autowired
    private PublicLinkServiceTemplate publicLinkServiceTemplate;

    /**
     * Registers this browser. The owner is the gateway-forwarded username, never
     * a value from the body.
     */
    public Result<Void> subscribe(PushSubscribeRequest request, String username) {
        return publicLinkServiceTemplate.execute(new ProcessCallback<PushSubscribeRequest, Void>() {
            @Override
            public PushSubscribeRequest getRequest() {
                return request;
            }

            @Override
            public void preProcess(PushSubscribeRequest req) {
                Assert.notNull(req, "Subscription is required.");
                Assert.hasText(req.getEndpoint(), "Push endpoint is required.");
                Assert.notNull(req.getKeys(), "Push subscription keys are required.");
                Assert.hasText(username, "An authenticated user is required.");
            }

            @Override
            public Void process() {
                notificationPushDomain.subscribe(username, request.getEndpoint(),
                        request.getKeys().getP256dh(), request.getKeys().getAuth());
                return null;
            }
        });
    }

    /** The browser unsubscribed itself, or the switch was turned off. */
    public Result<Void> unsubscribe(String endpoint) {
        return publicLinkServiceTemplate.execute(new ProcessCallback<String, Void>() {
            @Override
            public String getRequest() {
                return endpoint;
            }

            @Override
            public void preProcess(String req) {
                Assert.hasText(req, "Push endpoint is required.");
            }

            @Override
            public Void process() {
                notificationPushDomain.unsubscribe(endpoint);
                return null;
            }
        });
    }

    /** Lets the frontend decide whether offering the switch makes sense at all. */
    public Result<VapidPublicKeyResponse> vapidPublicKey() {
        return publicLinkServiceTemplate.execute(new ProcessCallback<Void, VapidPublicKeyResponse>() {
            @Override
            public Void getRequest() {
                return null;
            }

            @Override
            public void preProcess(Void request) {
                // No input: this only reports server configuration.
            }

            @Override
            public VapidPublicKeyResponse process() {
                return new VapidPublicKeyResponse(notificationPushDomain.getPublicKey(),
                        notificationPushDomain.isConfigured());
            }
        });
    }
}
