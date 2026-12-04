package com.qrpublic.apartment.user.response;

import lombok.Data;

import java.util.List;

/**
 * One page of the admin account list. Named {@code listUser} to match the
 * existing
 * user-list response, so the screen's paging helper is the same shape it
 * already
 * uses.
 */
@Data
public class AdminAccountListResponse {

    private int total;

    private List<AdminAccountResponse> listUser;
}
