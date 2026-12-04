package com.qrpublic.apartment.user.service.response;

import lombok.Data;

import java.util.List;

@Data
public class FoundUserResponse {
    private String userName;
    private String encodedPassword;
    private String name;
    private String email;
    /** The primary role; always the head of {@link #roles}. */
    private String role;
    /**
     * Every role the account holds. The gateway turns this list into one Spring
     * Security authority per entry, which is what makes an account able to be
     * SELLER and WRITER at once.
     */
    private List<String> roles;
    /** Whether the account may sign in at all. */
    private Boolean active;
    private Boolean mustChangePassword;
}
