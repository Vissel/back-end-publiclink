package com.qrpublic.apartment.repository;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A {@code @Lock} or {@code @Modifying} query needs an open transaction:
 * Hibernate
 * answers "Query requires transaction be in progress" otherwise, and in this
 * stack
 * the caller is often a reactive request thread that opens none. Two production
 * 500s came from exactly that - the admin OTP endpoint and the product-media
 * upload - so the rule is enforced rather than remembered.
 * <p>
 * The rule: every such query declares its own {@code @Transactional}. It joins
 * a
 * caller's transaction when one exists (propagation REQUIRED), so atomicity and
 * lock scope of the existing write flows are unchanged; when none exists it
 * opens
 * the transaction the query needs instead of failing.
 */
class RepositoryTransactionPolicyTest {

    private static final String REPOSITORY_CLASSES = "classpath*:com/qrpublic/apartment/**/*Repository.class";

    @Test
    void everyLockingOrModifyingQueryDeclaresItsOwnTransaction() throws Exception {
        List<String> offenders = new ArrayList<>();
        for (Resource resource : new PathMatchingResourcePatternResolver().getResources(REPOSITORY_CLASSES)) {
            Class<?> type = load(resource);
            if (type != null) {
                inspect(type, type.isAnnotationPresent(Transactional.class), offenders);
            }
        }
        assertThat(offenders)
                .as("@Lock/@Modifying without @Transactional fails at runtime with TransactionRequiredException")
                .isEmpty();
    }

    private static void inspect(Class<?> type, boolean typeIsTransactional, List<String> offenders) {
        for (Method method : type.getDeclaredMethods()) {
            boolean needsTransaction = method.isAnnotationPresent(Lock.class)
                    || method.isAnnotationPresent(Modifying.class);
            if (needsTransaction && !typeIsTransactional && !method.isAnnotationPresent(Transactional.class)) {
                offenders.add(type.getSimpleName() + "." + method.getName());
            }
        }
        // Environment and payment-plan repositories declare their locked finders on
        // nested interfaces, which getDeclaredMethods() of the outer type does not see.
        for (Class<?> nested : type.getDeclaredClasses()) {
            inspect(nested, nested.isAnnotationPresent(Transactional.class), offenders);
        }
    }

    private static Class<?> load(Resource resource) {
        try {
            String path = resource.getURL().getPath();
            int start = path.indexOf("com/qrpublic/apartment/");
            if (start < 0) {
                return null;
            }
            String name = path.substring(start, path.length() - ".class".length()).replace('/', '.');
            return Class.forName(name, false, RepositoryTransactionPolicyTest.class.getClassLoader());
        } catch (Exception | LinkageError notLoadable) {
            return null;
        }
    }
}
