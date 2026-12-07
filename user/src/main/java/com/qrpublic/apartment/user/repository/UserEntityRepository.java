package com.qrpublic.apartment.user.repository;

import com.qrpublic.apartment.user.entity.UserEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface UserEntityRepository extends JpaRepository<UserEntity, String> {
        /**
         * Find user by username
         *
         * @param username
         * @return
         */
        @Transactional
        @Lock(LockModeType.PESSIMISTIC_WRITE)
        Optional<UserEntity> findByUsername(String username);

        /**
         * Paged account search for the admin user-management screen.
         *
         * <p>
         * The role predicate matches EITHER place a role can live: the
         * {@code user_role_tbl} grant or the legacy {@code user_tbl.role} column.
         * During
         * the rollout, and for rows created before the migration script has run, the
         * join table is empty - filtering on it alone would show an administrator as
         * having no role at all, which is a lie the admin would act on.
         *
         * <p>
         * {@code activeFilter} is a plain string rather than a Boolean because the HQL
         * parser refuses to compare a boolean EXPRESSION with {@code =}, and "is this
         * account active" is unavoidably an expression: a legacy {@code is_active} of
         * null counts as active, which is what every existing reader of that column
         * already assumes. ACTIVE therefore has to match {@code true or null} while
         * INACTIVE matches only {@code false}.
         *
         * <p>
         * {@code usernames} is the escape hatch for a filter this table cannot answer
         * (email lives in the business database): the caller resolves the matching
         * names first and passes them in.
         */
        String FILTER_ACTIVE = "ACTIVE";
        String FILTER_INACTIVE = "INACTIVE";

        /**
         * The LIKE escape character. It is {@code !} rather than the conventional
         * backslash so the JPQL literal needs no double-escaping. Callers build the
         * full match pattern (see {@code AccountManageService}): the admin screen
         * keeps {@code %}/{@code _} as wildcards, while the buyer-plan picker escapes
         * them for a literal contains. Either way the escape character itself is
         * doubled so a stray {@code !} in the input still matches a literal {@code !}.
         */
        char LIKE_ESCAPE = '!';

        @Query("select u from UserEntity u where "
                        + "(:usernamePattern is null or lower(u.username) like :usernamePattern escape '!') "
                        + "and (:namePattern is null or lower(u.fullName) like :namePattern escape '!') "
                        + "and (:activeFilter is null "
                        + "     or (:activeFilter = 'ACTIVE' and (u.isActive = true or u.isActive is null)) "
                        + "     or (:activeFilter = 'INACTIVE' and u.isActive = false)) "
                        + "and (:role is null or u.role = :role or exists (select 1 from UserRoleEntity r "
                        + "     where r.userId = u.userId and r.role = :role)) "
                        + "and (:usernames is null or u.username in :usernames)")
        Page<UserEntity> searchAccounts(@Param("usernamePattern") String usernamePattern,
                        @Param("namePattern") String namePattern,
                        @Param("activeFilter") String activeFilter,
                        @Param("role") String role,
                        @Param("usernames") Collection<String> usernames,
                        Pageable pageable);

        /**
         * Accounts whose primary role is exactly {@code role}, active first.
         * Used by the migration-safe backfill and by nothing on a hot path.
         */
        @Query("select u from UserEntity u where u.role = :role order by u.username")
        List<UserEntity> findAllWithPrimaryRole(@Param("role") String role);

}
