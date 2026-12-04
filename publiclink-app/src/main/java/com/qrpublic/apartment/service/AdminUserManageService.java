package com.qrpublic.apartment.service;

import com.qrpublic.apartment.domain.user.AccountManageDomain;
import com.qrpublic.apartment.requestmodel.Pagination;
import com.qrpublic.apartment.template.model.Result;
import com.qrpublic.apartment.template.service.ProcessCallback;
import com.qrpublic.apartment.template.service.PublicLinkServiceTemplate;
import com.qrpublic.apartment.user.request.AdminAccountListRequest;
import com.qrpublic.apartment.user.request.AdminAccountRemoveRequest;
import com.qrpublic.apartment.user.request.AdminAccountStatusRequest;
import com.qrpublic.apartment.user.request.AdminAccountUpdateRequest;
import com.qrpublic.apartment.user.request.AdminRoleRequest;
import com.qrpublic.apartment.user.response.AdminAccountListResponse;
import com.qrpublic.apartment.user.response.AdminAccountRemoveResponse;
import com.qrpublic.apartment.user.response.AdminAccountResponse;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.Assert;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Admin user management: list accounts with their roles, grant and revoke
 * roles,
 * activate, deactivate, edit and remove.
 *
 * <p>
 * Separate from {@link AdminUserService}, which only creates accounts. Creation
 * answers "who is this person" and mints a business actor; everything here
 * changes
 * an account that already exists, and the two have different risk. Removal in
 * particular is irreversible, so its guards (never yourself, never the last
 * administrator) live in the account service rather than in this screen.
 *
 * <p>
 * Each method returns the {@link Result} contract the shared template produces.
 * The refusing cases carry a reason an administrator needs verbatim - "this is
 * the
 * last active administrator" is actionable, a bare 409 is not - so the
 * controller
 * returns the envelope rather than a bare payload, and the status comes from
 * the
 * error code.
 */
@Slf4j
@Service
public class AdminUserManageService {

    /**
     * Same shape the create-account dialog enforces, so one bad edit cannot strand
     * an account.
     */
    private static final Pattern EMAIL = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]{2,}$");

    @Autowired
    private PublicLinkServiceTemplate publicLinkServiceTemplate;

    @Autowired
    private AccountManageDomain accountManageDomain;

    public Result<List<String>> grantableRoles() {
        return publicLinkServiceTemplate.execute(new ProcessCallback<Object, List<String>>() {
            @Override
            public Object getRequest() {
                return null;
            }

            @Override
            public void preProcess(Object request) {
                // Nothing to validate: the list comes from the role registry.
            }

            @Override
            public List<String> process() {
                return accountManageDomain.grantableRoles();
            }
        });
    }

    public Result<AdminAccountListResponse> listAccounts(Pagination<AdminAccountListRequest> request,
            String adminUsername) {
        return publicLinkServiceTemplate
                .execute(new ProcessCallback<Pagination<AdminAccountListRequest>, AdminAccountListResponse>() {
                    @Override
                    public Pagination<AdminAccountListRequest> getRequest() {
                        return request;
                    }

                    @Override
                    public void preProcess(Pagination<AdminAccountListRequest> req) {
                        Assert.notNull(req, "Pagination request cannot be null.");
                        Assert.isTrue(req.getSize() >= 0, "Page size cannot be negative.");
                        Assert.isTrue(req.getPage() >= 0, "Page index cannot be negative.");
                        Assert.hasText(adminUsername, "Admin identity is required.");
                    }

                    @Override
                    public AdminAccountListResponse process() {
                        return accountManageDomain.listAccounts(request, adminUsername);
                    }
                });
    }

    public Result<AdminAccountResponse> addRole(AdminRoleRequest request, String adminUsername) {
        return publicLinkServiceTemplate.execute(new ProcessCallback<AdminRoleRequest, AdminAccountResponse>() {
            @Override
            public AdminRoleRequest getRequest() {
                return request;
            }

            @Override
            public void preProcess(AdminRoleRequest req) {
                assertRoleRequest(req, adminUsername);
            }

            @Override
            public AdminAccountResponse process() {
                return accountManageDomain.grantRole(request.getUsername(), request.getRole(), adminUsername);
            }
        });
    }

    public Result<AdminAccountResponse> revokeRole(AdminRoleRequest request, String adminUsername) {
        return publicLinkServiceTemplate.execute(new ProcessCallback<AdminRoleRequest, AdminAccountResponse>() {
            @Override
            public AdminRoleRequest getRequest() {
                return request;
            }

            @Override
            public void preProcess(AdminRoleRequest req) {
                assertRoleRequest(req, adminUsername);
            }

            @Override
            public AdminAccountResponse process() {
                return accountManageDomain.revokeRole(request.getUsername(), request.getRole(), adminUsername);
            }
        });
    }

    public Result<AdminAccountResponse> setStatus(AdminAccountStatusRequest request, String adminUsername) {
        return publicLinkServiceTemplate
                .execute(new ProcessCallback<AdminAccountStatusRequest, AdminAccountResponse>() {
                    @Override
                    public AdminAccountStatusRequest getRequest() {
                        return request;
                    }

                    @Override
                    public void preProcess(AdminAccountStatusRequest req) {
                        Assert.notNull(req, "Request is required.");
                        Assert.hasText(req.getUsername(), "Username is required.");
                        Assert.notNull(req.getActive(), "The active flag is required.");
                        Assert.hasText(adminUsername, "Admin identity is required.");
                    }

                    @Override
                    public AdminAccountResponse process() {
                        return accountManageDomain.setActive(
                                request.getUsername(), Boolean.TRUE.equals(request.getActive()), adminUsername);
                    }
                });
    }

    public Result<AdminAccountResponse> updateAccount(AdminAccountUpdateRequest request, String adminUsername) {
        return publicLinkServiceTemplate
                .execute(new ProcessCallback<AdminAccountUpdateRequest, AdminAccountResponse>() {
                    @Override
                    public AdminAccountUpdateRequest getRequest() {
                        return request;
                    }

                    @Override
                    public void preProcess(AdminAccountUpdateRequest req) {
                        Assert.notNull(req, "Request is required.");
                        Assert.hasText(req.getUsername(), "Username is required.");
                        Assert.hasText(adminUsername, "Admin identity is required.");
                        if (StringUtils.isNotBlank(req.getName()) && req.getName().trim().length() > 100) {
                            throw new IllegalArgumentException("Name must be at most 100 characters.");
                        }
                        if (StringUtils.isNotBlank(req.getEmail())
                                && (req.getEmail().trim().length() > 100 || !EMAIL.matcher(req.getEmail().trim())
                                        .matches())) {
                            throw new IllegalArgumentException(
                                    "Please enter a valid email address, or leave it empty.");
                        }
                    }

                    @Override
                    public AdminAccountResponse process() {
                        return accountManageDomain.update(
                                request.getUsername(), request.getName(), request.getEmail(), adminUsername);
                    }
                });
    }

    public Result<AdminAccountRemoveResponse> removeAccount(AdminAccountRemoveRequest request,
            String adminUsername) {
        return publicLinkServiceTemplate
                .execute(new ProcessCallback<AdminAccountRemoveRequest, AdminAccountRemoveResponse>() {
                    @Override
                    public AdminAccountRemoveRequest getRequest() {
                        return request;
                    }

                    @Override
                    public void preProcess(AdminAccountRemoveRequest req) {
                        Assert.notNull(req, "Request is required.");
                        Assert.hasText(req.getUsername(), "Username is required.");
                        Assert.hasText(adminUsername, "Admin identity is required.");
                    }

                    @Override
                    public AdminAccountRemoveResponse process() {
                        return accountManageDomain.remove(request.getUsername(), adminUsername);
                    }
                });
    }

    private void assertRoleRequest(AdminRoleRequest request, String adminUsername) {
        Assert.notNull(request, "Request is required.");
        Assert.hasText(request.getUsername(), "Username is required.");
        Assert.hasText(request.getRole(), "A role is required.");
        Assert.hasText(adminUsername, "Admin identity is required.");
    }
}
