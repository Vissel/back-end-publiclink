package com.qrpublic.apartment.user.repository;

import com.qrpublic.apartment.user.entity.UserEntity;
import com.qrpublic.apartment.user.entity.UserRoleEntity;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.ContextConfiguration;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The account search the admin user-management screen is built on, executed
 * against
 * real SQL.
 *
 * <p>
 * This exists because the whole multi-role promise lives or dies on one query,
 * and
 * the interesting cases are exactly the ones a mock cannot tell you about.
 * Filtering
 * by WRITER must find a seller whose primary role is still SELLER, which only
 * works
 * through the EXISTS subquery - comparing {@code user_tbl.role} would return
 * nothing
 * and every unit test with a stubbed repository would happily agree. And an
 * account
 * holding three roles must still be ONE row with ONE place in the pagination,
 * or the
 * admin's page sizes and totals silently drift as roles are granted.
 *
 * <p>
 * A nested configuration is used rather than {@code UserApplication} so the
 * slice
 * loads only JPA: the application context also builds an RSA client from a key
 * file
 * on disk, which has nothing to do with a query and would tie the suite to one
 * developer's home directory.
 */
@DataJpaTest(properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.datasource.driver-class-name=org.h2.Driver"
})
@ContextConfiguration(classes = UserEntityRepositorySearchTest.TestConfig.class)
class UserEntityRepositorySearchTest {

    @SpringBootConfiguration
    @EnableJpaRepositories(basePackageClasses = UserEntityRepository.class)
    @EntityScan(basePackageClasses = UserEntity.class)
    static class TestConfig {
    }

    @Autowired
    private UserEntityRepository userRepo;

    @Autowired
    private UserRoleRepository roleRepo;

    @Autowired
    private EntityManager entityManager;

    @BeforeEach
    void seed() {
        roleRepo.deleteAll();
        userRepo.deleteAll();

        // user01: the plan's headline case - a seller who was also granted writer.
        account("u-1", "user01", "User One", "SELLER", true, "WRITER");
        // an admin whose admin role came only from the legacy column (no grant row)
        account("u-2", "thachnnn", "Thach Nnn", "Admin", true);
        // a buyer with nothing extra
        account("u-3", "buyer99", "Nhu Buyer", "BUYER", true);
        // a seller an admin deactivated
        account("u-4", "sellerOff", "Tạm Ngừng", "SELLER", false, "WRITER");
        // a row whose active flag was never written, which every reader treats as
        // usable
        account("u-5", "legacyRow", "Legacy Account", "SELLER", null);

        entityManager.flush();
    }

    @Test
    void roleFilterMatchesASecondaryGrantNotJustThePrimaryRole() {
        Page<UserEntity> writers = search(null, null, null, "WRITER", null);

        assertThat(writers.getContent()).extracting(UserEntity::getUsername)
                .containsExactly("sellerOff", "user01");
    }

    @Test
    void oneAccountIsOneRowHoweverManyRolesItHolds() {
        Page<UserEntity> sellers = search(null, null, null, "SELLER", null);

        // user01 carries SELLER and WRITER; it must not be listed twice, and the
        // count must be the number of accounts so the pagination stays honest.
        assertThat(sellers.getContent()).extracting(UserEntity::getUsername)
                .containsExactly("legacyRow", "sellerOff", "user01");
        assertThat(sellers.getTotalElements()).isEqualTo(3);
    }

    @Test
    void anUnsetActiveFlagStillReadsAsActive() {
        Page<UserEntity> active = search(null, null, UserEntityRepository.FILTER_ACTIVE, null, null);

        assertThat(active.getContent()).extracting(UserEntity::getUsername)
                .contains("legacyRow", "user01");
        assertThat(active.getContent()).extracting(UserEntity::getUsername)
                .doesNotContain("sellerOff");
    }

    @Test
    void theActiveFilterAlsoFindsOnlyDeactivatedAccounts() {
        Page<UserEntity> inactive = search(null, null, UserEntityRepository.FILTER_INACTIVE, null, null);

        assertThat(inactive.getContent()).extracting(UserEntity::getUsername)
                .containsExactly("sellerOff");
    }

    @Test
    void aNullUsernamesFilterRestrictsNothing() {
        Page<UserEntity> all = search(null, null, null, null, null);

        assertThat(all.getTotalElements()).isEqualTo(5);
    }

    /**
     * The email filter cannot run inside user_schema, so the caller resolves names
     * first and passes them in. An empty list is not the same question as null and
     * must not degrade into "everything".
     */
    @Test
    void aUsernamesListNarrowsAndAnEmptyOneMatchesNothing() {
        Page<UserEntity> narrowed = search(null, null, null, null, List.of("user01", "buyer99"));

        assertThat(narrowed.getContent()).extracting(UserEntity::getUsername)
                .containsExactly("buyer99", "user01");

        assertThat(search(null, null, null, null, List.of()).getContent()).isEmpty();
    }

    @Test
    void textFiltersIgnoreCaseAndMatchFragments() {
        assertThat(search("USER01", null, null, null, null).getTotalElements()).isEqualTo(1);
        assertThat(search(null, "thach", null, null, null).getTotalElements()).isEqualTo(1);
    }

    @Test
    void filtersCombineSoAWriterFilterCannotLeakAnAdmin() {
        Page<UserEntity> writersOnly = search(null, null, UserEntityRepository.FILTER_ACTIVE, "WRITER", null);

        assertThat(writersOnly.getContent()).extracting(UserEntity::getUsername)
                .containsExactly("user01");
    }

    /**
     * A row whose only role is the legacy column has no grant to search.
     *
     * Until the migration script backfills {@code user_role_tbl}, which is the
     * state every environment is in the moment this ships, the join table alone
     * would report an administrator as holding no role. The filter therefore has to
     * read both places, exactly as the last-admin guard already does.
     */
    @Test
    void aLegacyPrimaryRoleWithoutAGrantRowIsStillFound() {
        assertThat(search(null, null, null, "Admin", null).getContent())
                .extracting(UserEntity::getUsername).containsExactly("thachnnn");
    }

    private Page<UserEntity> search(String username, String name, String activeFilter, String role,
            List<String> usernames) {
        // searchAccounts now takes a prebuilt LIKE pattern; these cases want the
        // plain contains semantics the admin screen uses (no wildcard escaping).
        return userRepo.searchAccounts(pattern(username), pattern(name), activeFilter, role, usernames,
                PageRequest.of(0, 20, Sort.by(Sort.Direction.ASC, "username")));
    }

    private static String pattern(String raw) {
        return raw == null ? null : "%" + raw.toLowerCase() + "%";
    }

    private void account(String userId, String username, String fullName, String primaryRole,
            Boolean active, String... extraRoles) {
        UserEntity user = new UserEntity();
        user.setUserId(userId);
        user.setUsername(username);
        user.setFullName(fullName);
        user.setPassword("hash-" + userId);
        user.setRole(primaryRole);
        user.setIsActive(active);
        user.setMustChangePassword(false);
        userRepo.saveAndFlush(user);

        if (extraRoles.length > 0) {
            for (String extra : extraRoles) {
                roleRepo.save(new UserRoleEntity(userId, extra, "thachnnn"));
            }
            entityManager.flush();
        }
    }
}
