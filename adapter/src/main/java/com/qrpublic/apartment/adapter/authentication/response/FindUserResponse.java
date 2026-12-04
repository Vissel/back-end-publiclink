package com.qrpublic.apartment.adapter.authentication.response;

import lombok.Data;

import java.util.List;

@Data
public class FindUserResponse {
    private String userName;
    private String encodedPassword;
    private String name;
    private String email;
    /**
     * The primary role, kept as a separate field because it existed first and
     * callers such as {@code CallerRoleService} and the JWT {@code role} claim
     * read it directly. It is always the head of {@link #roles}.
     */
    private String role;
    /**
     * Every role the account holds, primary first. Null only when talking to an
     * account service predating multi-role, so readers must fall back to
     * {@link #role} rather than treating null as "no roles".
     */
    private List<String> roles;
    /** Whether the account may sign in. Null means an older caller said nothing. */
    private Boolean active;
    private Boolean mustChangePassword;
}
