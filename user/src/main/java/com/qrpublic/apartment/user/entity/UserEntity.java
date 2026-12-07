package com.qrpublic.apartment.user.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.sql.Timestamp;
import java.util.List;

@Entity
@Table(name = "user_tbl")
@Getter
@Setter
@NoArgsConstructor
public class UserEntity {
    @Id
    private String userId;

    /**
     * Login identity, unique across accounts. The yoga buyer-plan NEW branch
     * relies on this constraint to make create-only provisioning atomic: two
     * concurrent attempts at the same brand-new username cannot both insert.
     * Adding it to a populated table with existing duplicates fails at startup -
     * the deliberate rollout gate, not a bug to paper over.
     */
    @Column(unique = true)
    private String username;
    private String password;
    private String fullName;

    @OneToMany(mappedBy = "user", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    private List<ProfileEntity> profiles;
    private String role;
    private Boolean isActive;
    private Boolean mustChangePassword;

    @Column(updatable = false, insertable = false)
    private Timestamp createdAt;

    @OneToMany(mappedBy = "user", cascade = CascadeType.ALL, fetch = FetchType.LAZY)
    private List<UserAuthEntity> userAuthentication;

    @Version
    private long version;
}
