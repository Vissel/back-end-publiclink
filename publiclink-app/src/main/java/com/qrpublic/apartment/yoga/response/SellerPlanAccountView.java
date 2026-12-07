package com.qrpublic.apartment.yoga.response;

import lombok.Data;

import java.util.List;

/**
 * One selectable account in the buyer-plan picker. Credential-free by design:
 * only what a seller needs to recognise and choose the right person. An
 * inactive account is returned so it is never mistaken for "no such person",
 * but the frontend marks it unselectable.
 */
@Data
public class SellerPlanAccountView {
    private String userId;
    private String username;
    private String fullName;
    /** Effective roles (primary first); the picker shows the seller/buyer half. */
    private List<String> roles;
    private boolean active;
}
