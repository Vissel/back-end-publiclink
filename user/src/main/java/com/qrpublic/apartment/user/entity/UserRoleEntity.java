package com.qrpublic.apartment.user.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.sql.Timestamp;

/**
 * One role granted to one account. A row IS the grant: adding a role inserts,
 * revoking deletes. There is deliberately no {@code @ManyToOne} to
 * {@link UserEntity} and no matching {@code @OneToMany} on the user side.
 *
 * <p>
 * Two reasons. First, {@code user_tbl} carries a {@code @Version} column and an
 * owning collection would make every grant a version bump on the account row,
 * colliding with a concurrent profile save. Second, an orphan-removal
 * collection
 * on this entity graph has already cost this codebase a 500 once (a product
 * image
 * replace dereferenced an uninitialised collection); a plain child row with its
 * own repository cannot fail that way.
 *
 * <p>
 * {@code role} holds a canonical authority string from the shared role registry
 * (for example {@code SELLER}, {@code WRITER}), never a {@code ROLE_}-prefixed
 * value and never a display label.
 *
 * <p>
 * The table is created by {@code spring.jpa.hibernate.ddl-auto=update} on this
 * service, which owns {@code user_schema}.
 */
@Entity
@Table(name = "user_role_tbl", uniqueConstraints = @UniqueConstraint(name = "uk_user_role", columnNames = { "user_id",
        "role" }))
@Getter
@Setter
@NoArgsConstructor
public class UserRoleEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Matches {@code user_tbl.user_id}; no FK so the grant outlives nothing. */
    @Column(name = "user_id", nullable = false)
    private String userId;

    @Column(name = "role", nullable = false, length = 64)
    private String role;

    /** Username of the admin who granted it, or {@code migration}. */
    @Column(name = "granted_by", length = 64)
    private String grantedBy;

    @Column(name = "created_at", updatable = false, insertable = false)
    private Timestamp createdAt;

    public UserRoleEntity(String userId, String role, String grantedBy) {
        this.userId = userId;
        this.role = role;
        this.grantedBy = grantedBy;
    }
}
