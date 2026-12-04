package com.qrpublic.apartment.adapter.user.response;

import lombok.Data;

import java.util.List;

/**
 * One page of identity accounts. {@code total} counts distinct ACCOUNTS
 * matching
 * the filter, never role rows, so the admin table's pagination stays honest
 * when
 * an account holds several roles.
 */
@Data
public class AccountPageResponse {

    private int total;

    private List<AccountDTO> listAccount;
}
