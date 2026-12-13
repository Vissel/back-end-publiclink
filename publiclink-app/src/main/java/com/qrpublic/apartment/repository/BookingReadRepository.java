package com.qrpublic.apartment.repository;

import com.qrpublic.apartment.entity.Order;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

/**
 * Read-only projections for the unified booking list. Booking-domain rows live
 * in three different tables (order, yoga_booking, badminton_booking), so a
 * single generic query cannot cover them. Each method returns the SAME
 * 21-column shape so the service maps them through one code path:
 *
 * <pre>
 * kind, recordId, reference, envId, publicLink, productName,
 * buyerName, buyerUsername, createdAt, serviceDate, startTime, endTime,
 * itemTitle, coach, quantity, status, paid, attended, delivered, paymentMode, unit, slug
 * </pre>
 *
 * The product name is resolved to the first product row of the environment's
 * request (MIN product_id), the same convention every other read path uses.
 * The trailing slug is the short-link alias of the environment; the mapper
 * prefers it over the raw token in the publicLink column.
 */
public interface BookingReadRepository extends JpaRepository<Order, Long> {

        /** First product row of the environment's request, for the display name. */
        String PRODUCT_JOIN = " LEFT JOIN (SELECT req_id, MIN(product_id) AS pid FROM product GROUP BY req_id) pmin"
                        + " ON pmin.req_id = se.req_id LEFT JOIN product p ON p.product_id = pmin.pid ";

        String YOGA_FILTER_TAIL = " AND (:q IS NULL"
                        + " OR LOWER(b.buyer_name) LIKE CONCAT('%', :q, '%')"
                        + " OR LOWER(b.buyer_username) LIKE CONCAT('%', :q, '%')"
                        + " OR LOWER(c.title) LIKE CONCAT('%', :q, '%')"
                        + " OR LOWER(c.coach) LIKE CONCAT('%', :q, '%')"
                        + " OR LOWER(b.status) LIKE CONCAT('%', :q, '%'))";

        String BADMINTON_FILTER_TAIL = " AND (:q IS NULL"
                        + " OR LOWER(b.buyer_name) LIKE CONCAT('%', :q, '%')"
                        + " OR LOWER(b.buyer_username) LIKE CONCAT('%', :q, '%')"
                        + " OR LOWER(c.court_name) LIKE CONCAT('%', :q, '%')"
                        + " OR LOWER(b.status) LIKE CONCAT('%', :q, '%'))";

        String ORDER_FILTER_TAIL = " AND (:q IS NULL"
                        + " OR LOWER(o.buyer_name) LIKE CONCAT('%', :q, '%')"
                        + " OR LOWER(o.buyer_username) LIKE CONCAT('%', :q, '%')"
                        + " OR LOWER(p.product_name) LIKE CONCAT('%', :q, '%')"
                        + " OR LOWER(o.unit) LIKE CONCAT('%', :q, '%'))";

        String YOGA_SELECT = "SELECT 'YOGA', CAST(b.booking_id AS CHAR), b.booking_code, se.env_id, se.public_link, p.product_name,"
                        + " b.buyer_name, b.buyer_username, b.created_at, b.booking_date, c.start_time, c.end_time,"
                        + " c.title, c.coach, 1, b.status, b.paid, b.attended, 0, b.payment_mode, NULL, se.slug"
                        + " FROM yoga_booking b JOIN yoga_class c ON c.class_id = b.class_id"
                        + " JOIN sale_environment se ON se.env_id = c.env_id";

        String BADMINTON_SELECT = "SELECT 'BADMINTON', CAST(b.booking_id AS CHAR), b.booking_code, se.env_id, se.public_link, p.product_name,"
                        + " b.buyer_name, b.buyer_username, b.created_at, b.booking_date, b.start_time, b.end_time,"
                        + " c.court_name, NULL, 1, b.status, (b.status IN ('WAITING_CONFIRM','CONFIRMED')), 0, 0, NULL, NULL, se.slug"
                        + " FROM badminton_booking b JOIN badminton_court c ON c.court_id = b.court_id"
                        + " JOIN sale_environment se ON se.env_id = c.env_id";

        String ORDER_SELECT = "SELECT 'ORDER', CAST(o.order_id AS CHAR), CAST(o.order_id AS CHAR), se.env_id, se.public_link, p.product_name,"
                        + " o.buyer_name, o.buyer_username, o.ordered_at, NULL, NULL, NULL,"
                        + " p.product_name, NULL, o.amount, 'ORDERED', o.get_money, 0, o.delivered, NULL, o.unit, se.slug"
                        + " FROM `order` o JOIN sale_environment se ON se.env_id = o.env_id";

        // The yoga queries all alias the booking table as `b`; refer to real
        // columns, never to a select-list alias such as `record_id` - MySQL rejects
        // "Unknown column 'record_id' in 'order clause'" and the whole list 500s.
        String ORDER_BY_REC = " ORDER BY b.created_at DESC, b.booking_id DESC LIMIT :limit";

        // ── Yoga ─────────────────────────────────────────────────────────────────

        @Query(value = YOGA_SELECT + PRODUCT_JOIN + " WHERE se.env_id = :envId" + YOGA_FILTER_TAIL
                        + ORDER_BY_REC, nativeQuery = true)
        List<Object[]> findYogaByEnv(@Param("envId") String envId, @Param("q") String q, @Param("limit") int limit);

        @Query(value = YOGA_SELECT + PRODUCT_JOIN + " WHERE se.env_id = :envId AND b.buyer_username = :username"
                        + YOGA_FILTER_TAIL
                        + " ORDER BY b.created_at DESC, b.booking_id DESC LIMIT :limit", nativeQuery = true)
        List<Object[]> findYogaByEnvBuyer(@Param("envId") String envId, @Param("username") String username,
                        @Param("q") String q, @Param("limit") int limit);

        @Query(value = YOGA_SELECT + PRODUCT_JOIN + " WHERE b.buyer_username = :username"
                        + YOGA_FILTER_TAIL
                        + " ORDER BY b.created_at DESC, b.booking_id DESC LIMIT :limit", nativeQuery = true)
        List<Object[]> findYogaByBuyer(@Param("username") String username, @Param("q") String q,
                        @Param("limit") int limit);

        // ── Badminton ────────────────────────────────────────────────────────────

        @Query(value = BADMINTON_SELECT + PRODUCT_JOIN + " WHERE se.env_id = :envId" + BADMINTON_FILTER_TAIL
                        + " ORDER BY b.created_at DESC, b.booking_id DESC LIMIT :limit", nativeQuery = true)
        List<Object[]> findBadmintonByEnv(@Param("envId") String envId, @Param("q") String q,
                        @Param("limit") int limit);

        @Query(value = BADMINTON_SELECT + PRODUCT_JOIN + " WHERE se.env_id = :envId AND b.buyer_username = :username"
                        + BADMINTON_FILTER_TAIL
                        + " ORDER BY b.created_at DESC, b.booking_id DESC LIMIT :limit", nativeQuery = true)
        List<Object[]> findBadmintonByEnvBuyer(@Param("envId") String envId, @Param("username") String username,
                        @Param("q") String q, @Param("limit") int limit);

        @Query(value = BADMINTON_SELECT + PRODUCT_JOIN + " WHERE b.buyer_username = :username"
                        + BADMINTON_FILTER_TAIL
                        + " ORDER BY b.created_at DESC, b.booking_id DESC LIMIT :limit", nativeQuery = true)
        List<Object[]> findBadmintonByBuyer(@Param("username") String username, @Param("q") String q,
                        @Param("limit") int limit);

        // ── Standard orders ──────────────────────────────────────────────────────

        @Query(value = ORDER_SELECT + PRODUCT_JOIN + " WHERE se.env_id = :envId" + ORDER_FILTER_TAIL
                        + " ORDER BY o.ordered_at DESC, o.order_id DESC LIMIT :limit", nativeQuery = true)
        List<Object[]> findOrdersByEnv(@Param("envId") String envId, @Param("q") String q, @Param("limit") int limit);

        @Query(value = ORDER_SELECT + PRODUCT_JOIN + " WHERE se.env_id = :envId AND o.buyer_username = :username"
                        + ORDER_FILTER_TAIL
                        + " ORDER BY o.ordered_at DESC, o.order_id DESC LIMIT :limit", nativeQuery = true)
        List<Object[]> findOrdersByEnvBuyer(@Param("envId") String envId, @Param("username") String username,
                        @Param("q") String q, @Param("limit") int limit);

        @Query(value = ORDER_SELECT + PRODUCT_JOIN + " WHERE o.buyer_username = :username"
                        + ORDER_FILTER_TAIL
                        + " ORDER BY o.ordered_at DESC, o.order_id DESC LIMIT :limit", nativeQuery = true)
        List<Object[]> findOrdersByBuyer(@Param("username") String username, @Param("q") String q,
                        @Param("limit") int limit);
}
