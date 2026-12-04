package com.qrpublic.apartment.user.repository;

import com.qrpublic.apartment.user.entity.UserRoleEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface UserRoleRepository extends JpaRepository<UserRoleEntity, Long> {

    @Query("select r from UserRoleEntity r where r.userId = :userId order by r.id")
    List<UserRoleEntity> findByUserId(@Param("userId") String userId);

    /**
     * Roles for a whole page of accounts in one query, so the user-management
     * list costs two statements rather than one per row.
     */
    @Query("select r from UserRoleEntity r where r.userId in :userIds order by r.id")
    List<UserRoleEntity> findByUserIdIn(@Param("userIds") Collection<String> userIds);

    boolean existsByUserIdAndRole(String userId, String role);

    void deleteByUserId(String userId);

    /**
     * How many ACTIVE accounts still hold at least one of {@code roles}, optionally
     * ignoring one account.
     *
     * <p>
     * This is the last-administrator guard, and it deliberately counts the union of
     * both places a role can live: {@code user_tbl.role} (rows that predate the
     * join table, or a fresh install before the migration script has run) and
     * {@code user_role_tbl}. Counting only the join table would let an admin revoke
     * the only account whose admin came from the legacy column, and nothing in the
     * workspace would be reachable afterwards.
     *
     * <p>
     * A legacy {@code is_active} of null counts as active, matching every existing
     * reader of that column.
     */
    @Query("select count(distinct u.userId) from UserEntity u where "
            + "(u.isActive = true or u.isActive is null) "
            + "and (:excludeUserId is null or u.userId <> :excludeUserId) "
            + "and (u.role in :roles or exists (select 1 from UserRoleEntity r "
            + "     where r.userId = u.userId and r.role in :roles))")
    long countActiveHoldingAny(@Param("roles") Collection<String> roles,
            @Param("excludeUserId") String excludeUserId);
}
