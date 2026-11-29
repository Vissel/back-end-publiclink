package com.qrpublic.apartment.user.service.response;

import lombok.Data;

@Data
public class UserPasswordStatusResponse {
    private String userName;
    private boolean passwordSet;
}
