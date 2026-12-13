package com.qrpublic.apartment.service;

import com.qrpublic.apartment.booking.request.BookingGroupItemsRequest;
import com.qrpublic.apartment.booking.request.BookingHistoryRequest;
import com.qrpublic.apartment.booking.request.BookingListRequest;
import com.qrpublic.apartment.booking.response.BookingGroupDTO;
import com.qrpublic.apartment.booking.response.BookingListResponse;
import com.qrpublic.apartment.booking.response.BookingRecordDTO;
import com.qrpublic.apartment.constant.LinkConstant;
import com.qrpublic.apartment.entity.SaleEnvironment;
import com.qrpublic.apartment.exception.ApplicationException;
import com.qrpublic.apartment.exception.ResourceNotFoundException;
import com.qrpublic.apartment.repository.BookingReadRepository;
import com.qrpublic.apartment.repository.SaleEnvironmentRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Unified read side of every booking/order type. One environment is one
 * product type, so the product list only queries the table(s) that type owns;
 * the cross-product history merges all three. Authorization is resolved from
 * the public link token plus the gateway-forwarded caller identity:
 *
 * <ul>
 * <li>owner (or admin acting for them): buyers grouped by display name;</li>
 * <li>any other signed-in account: only their own rows, flat;</li>
 * <li>anonymous guest: refused - a guest has no identity to scope by.</li>
 * </ul>
 *
 * Grouping by display name is presentation only; a name never grants access.
 */
@Slf4j
@Service
public class BookingReadService {

    private static final int MAX_PAGE_SIZE = 100;
    private static final int DEFAULT_PAGE_SIZE = 30;
    /** Hard cap so a pathological environment cannot return an unbounded set. */
    private static final int HARD_LIMIT = 5000;
    private static final String UNKNOWN_KEY = "__unknown__";
    private static final String UNKNOWN_NAME = "\u2014";

    @Autowired
    private BookingReadRepository bookingReadRepository;

    @Autowired
    private SaleEnvironmentRepository saleEnvironmentRepository;

    @Autowired
    private com.qrpublic.apartment.service.LinkService linkService;

    @Autowired
    private com.qrpublic.apartment.core.service.CoreYogaEnvironmentService coreYogaEnvironmentService;

    @Autowired
    private com.qrpublic.apartment.service.CallerRoleService callerRoleService;

    /** Product page list. */
    @Transactional(readOnly = true)
    public BookingListResponse productList(BookingListRequest request, String caller) {
        requireText(request.getToken(), "Link token is required.");
        SaleEnvironment env = resolveEnv(request.getToken());
        String owner = env.getRequest() != null ? env.getRequest().getSellerName() : null;
        boolean sellerView = callerRoleService.isOwnerOrAdmin(caller, owner);

        int page = normalizePage(request.getPage());
        int size = normalizeSize(request.getSize());
        String q = normalizeQuery(request.getQ());

        if (!sellerView && (caller == null || caller.isBlank())) {
            throw new ApplicationException("Please sign in to see your bookings.", 401);
        }

        List<BookingRecordDTO> rows = loadEnvRows(env.getEnvId(), sellerView ? null : caller,
                sellerView, q);

        BookingListResponse response = new BookingListResponse();
        response.setSellerView(sellerView);
        response.setPage(page);
        response.setSize(size);

        if (sellerView) {
            List<BookingGroupDTO> groups = groupByName(rows);
            int from = Math.min(groups.size(), (page - 1) * size);
            int to = Math.min(groups.size(), from + size);
            response.setGroups(new ArrayList<>(groups.subList(from, to)));
            response.setTotal(groups.size());
            response.setHasMore(to < groups.size());
        } else {
            paginateRecords(rows, page, size, response);
        }
        return response;
    }

    /** Seller drill-down into one buyer group. */
    @Transactional(readOnly = true)
    public BookingListResponse groupItems(BookingGroupItemsRequest request, String caller) {
        requireText(request.getToken(), "Link token is required.");
        SaleEnvironment env = resolveEnv(request.getToken());
        String owner = env.getRequest() != null ? env.getRequest().getSellerName() : null;
        if (!callerRoleService.isOwnerOrAdmin(caller, owner)) {
            throw new ApplicationException("Only the seller can open a buyer group.", 403);
        }
        int page = normalizePage(request.getPage());
        int size = normalizeSize(request.getSize());
        List<BookingRecordDTO> rows = loadEnvRows(env.getEnvId(), null, true, normalizeQuery(request.getQ()));
        String groupKey = normalizeGroupKey(request.getGroupKey());
        List<BookingRecordDTO> mine = rows.stream().filter(r -> groupKey.equals(recordGroupKey(r))).toList();

        BookingListResponse response = new BookingListResponse();
        response.setSellerView(true);
        response.setPage(page);
        response.setSize(size);
        paginateRecords(mine, page, size, response);
        return response;
    }

    /** The signed-in caller's own purchases across every product. */
    @Transactional(readOnly = true)
    public BookingListResponse history(BookingHistoryRequest request, String caller) {
        if (caller == null || caller.isBlank()) {
            throw new ApplicationException("Please sign in to see your history.", 401);
        }
        int page = normalizePage(request.getPage());
        int size = normalizeSize(request.getSize());
        String q = normalizeQuery(request.getQ());

        List<BookingRecordDTO> rows = new ArrayList<>();
        rows.addAll(toRecords(bookingReadRepository.findYogaByBuyer(caller, q, HARD_LIMIT)));
        rows.addAll(toRecords(bookingReadRepository.findBadmintonByBuyer(caller, q, HARD_LIMIT)));
        rows.addAll(toRecords(bookingReadRepository.findOrdersByBuyer(caller, q, HARD_LIMIT)));
        rows.sort(recordComparator());

        BookingListResponse response = new BookingListResponse();
        response.setSellerView(false);
        response.setPage(page);
        response.setSize(size);
        paginateRecords(rows, page, size, response);
        return response;
    }

    // ── Internals ────────────────────────────────────────────────────────────

    private SaleEnvironment resolveEnv(String token) {
        if (!linkService.validateLinkButNotExpiredValidation(token)) {
            throw new ApplicationException("Invalid link.", 401);
        }
        String requestUuid = (String) linkService.extractClaimByKey(token, LinkConstant.CLAIM_SUBJECT);
        return saleEnvironmentRepository.findByRequestReqUuid(requestUuid)
                .orElseThrow(() -> new ResourceNotFoundException("Environment not found for request: " + requestUuid));
    }

    /**
     * All rows of one environment. The environment is one product type, so only
     * that type's table is queried; the type is read from the environment model
     * using the same convention as every other read path.
     */
    private List<BookingRecordDTO> loadEnvRows(String envId, String username, boolean sellerView, String q) {
        com.qrpublic.apartment.core.model.YogaEnvModel model = coreYogaEnvironmentService.resolveByEnvId(envId);
        String type = model.getProductType() == null ? "STANDARD" : model.getProductType();
        List<BookingRecordDTO> rows = new ArrayList<>();
        try {
            if ("YOGA_BOOKING".equals(type)) {
                rows.addAll(sellerView
                        ? toRecords(bookingReadRepository.findYogaByEnv(envId, q, HARD_LIMIT))
                        : toRecords(bookingReadRepository.findYogaByEnvBuyer(envId, username, q, HARD_LIMIT)));
            } else if ("BADMINTON_COURT".equals(type)) {
                rows.addAll(sellerView
                        ? toRecords(bookingReadRepository.findBadmintonByEnv(envId, q, HARD_LIMIT))
                        : toRecords(bookingReadRepository.findBadmintonByEnvBuyer(envId, username, q, HARD_LIMIT)));
            } else {
                rows.addAll(sellerView
                        ? toRecords(bookingReadRepository.findOrdersByEnv(envId, q, HARD_LIMIT))
                        : toRecords(bookingReadRepository.findOrdersByEnvBuyer(envId, username, q, HARD_LIMIT)));
            }
        } catch (Exception e) {
            log.error("Booking list load failed for env [{}]: {}", envId, e.getMessage(), e);
            throw new ApplicationException("Failed to load the booking list.", 500);
        }
        rows.sort(recordComparator());
        return rows;
    }

    private void paginateRecords(List<BookingRecordDTO> rows, int page, int size, BookingListResponse response) {
        int from = Math.min(rows.size(), (page - 1) * size);
        int to = Math.min(rows.size(), from + size);
        response.setRecords(new ArrayList<>(rows.subList(from, to)));
        response.setTotal(rows.size());
        response.setHasMore(to < rows.size());
    }

    private List<BookingGroupDTO> groupByName(List<BookingRecordDTO> rows) {
        Map<String, BookingGroupDTO> groups = new LinkedHashMap<>();
        Map<String, Long> latest = new LinkedHashMap<>();
        for (BookingRecordDTO r : rows) {
            String key = recordGroupKey(r);
            BookingGroupDTO group = groups.computeIfAbsent(key, k -> {
                BookingGroupDTO g = new BookingGroupDTO();
                g.setKey(k);
                g.setDisplayName(displayNameOf(r));
                g.setRecords(new ArrayList<>());
                return g;
            });
            group.getRecords().add(r);
            group.setTotal(group.getRecords().size());
            if (!r.isGuest()) {
                group.setHasAccount(true);
            }
            long ts = parseSortKey(r.getBookedAt());
            latest.merge(key, ts, Math::max);
        }
        List<BookingGroupDTO> ordered = new ArrayList<>(groups.values());
        ordered.sort(Comparator.comparingLong((BookingGroupDTO g) -> latest.getOrDefault(g.getKey(), 0L)).reversed());
        return ordered;
    }

    private String recordGroupKey(BookingRecordDTO r) {
        String name = r.getBuyerName();
        if (name != null && !name.isBlank()) {
            return name.trim().toLowerCase(Locale.ROOT);
        }
        if (r.getBuyerUsername() != null && !r.getBuyerUsername().isBlank()) {
            return r.getBuyerUsername().trim().toLowerCase(Locale.ROOT);
        }
        return UNKNOWN_KEY;
    }

    private String displayNameOf(BookingRecordDTO r) {
        if (r.getBuyerName() != null && !r.getBuyerName().isBlank()) {
            return r.getBuyerName().trim();
        }
        if (r.getBuyerUsername() != null && !r.getBuyerUsername().isBlank()) {
            return r.getBuyerUsername();
        }
        return UNKNOWN_NAME;
    }

    private String normalizeGroupKey(String groupKey) {
        if (groupKey == null || groupKey.isBlank()) {
            return UNKNOWN_KEY;
        }
        return groupKey.trim().toLowerCase(Locale.ROOT);
    }

    private Comparator<BookingRecordDTO> recordComparator() {
        return Comparator.comparingLong((BookingRecordDTO r) -> parseSortKey(r.getBookedAt())).reversed()
                .thenComparing(r -> r.getRecordId() == null ? "" : r.getRecordId(), Comparator.reverseOrder());
    }

    private long parseSortKey(String bookedAt) {
        if (bookedAt == null || bookedAt.isBlank()) {
            return 0L;
        }
        try {
            return java.sql.Timestamp.valueOf(bookedAt.replace('T', ' ')).getTime();
        } catch (Exception e) {
            return 0L;
        }
    }

    private List<BookingRecordDTO> toRecords(List<Object[]> rows) {
        List<BookingRecordDTO> out = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            out.add(mapRow(row));
        }
        return out;
    }

    private BookingRecordDTO mapRow(Object[] row) {
        BookingRecordDTO dto = new BookingRecordDTO();
        dto.setKind(str(row[0]));
        dto.setRecordId(str(row[1]));
        dto.setReference(str(row[2]));
        dto.setEnvId(str(row[3]));
        // Prefer the stable short link; rows awaiting the slug backfill keep
        // the bare token shape the frontend already understands.
        String slug = row.length > 21 ? str(row[21]) : null;
        dto.setPublicLink(slug != null && !slug.isBlank()
                ? com.qrpublic.apartment.core.linkBuilder.LinkBuilder.buildShortLink(slug)
                : str(row[4]));
        dto.setProductName(str(row[5]));
        dto.setBuyerName(str(row[6]));
        dto.setBuyerUsername(str(row[7]));
        dto.setGuest(dto.getBuyerUsername() == null || dto.getBuyerUsername().isBlank());
        dto.setBookedAt(timestampStr(row[8]));
        dto.setServiceDate(dateStr(row[9]));
        dto.setStartTime(timeStr(row[10]));
        dto.setEndTime(timeStr(row[11]));
        dto.setItemTitle(str(row[12]));
        dto.setCoach(str(row[13]));
        dto.setQuantity(intOf(row[14]));
        dto.setStatus(str(row[15]));
        dto.setPaid(boolOf(row[16]));
        dto.setAttended(boolOf(row[17]));
        dto.setDelivered(boolOf(row[18]));
        dto.setPaymentMode(str(row[19]));
        dto.setUnit(str(row[20]));
        return dto;
    }

    // ── Robust column conversion (Hibernate may hand back JDBC or java.time) ──

    private String str(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private int normalizePage(Integer page) {
        return page == null || page < 1 ? 1 : page;
    }

    private int normalizeSize(Integer size) {
        if (size == null || size < 1) {
            return DEFAULT_PAGE_SIZE;
        }
        return Math.min(size, MAX_PAGE_SIZE);
    }

    private String normalizeQuery(String q) {
        if (q == null) {
            return null;
        }
        String trimmed = q.trim();
        return trimmed.isEmpty() ? null : trimmed.toLowerCase(Locale.ROOT);
    }

    private void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new ApplicationException(message, 400);
        }
    }

    private Boolean boolOf(Object v) {
        if (v == null)
            return Boolean.FALSE;
        if (v instanceof Boolean b)
            return b;
        if (v instanceof Number n)
            return n.intValue() != 0;
        String s = String.valueOf(v);
        return "1".equals(s) || "true".equalsIgnoreCase(s);
    }

    private Integer intOf(Object v) {
        if (v == null)
            return null;
        if (v instanceof Number n)
            return n.intValue();
        try {
            return Integer.parseInt(String.valueOf(v));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String dateStr(Object v) {
        if (v == null)
            return null;
        if (v instanceof LocalDate ld)
            return ld.toString();
        if (v instanceof Date d)
            return d.toLocalDate().toString();
        if (v instanceof Timestamp ts)
            return ts.toLocalDateTime().toLocalDate().toString();
        String s = String.valueOf(v);
        return s.length() >= 10 ? s.substring(0, 10) : s;
    }

    private String timeStr(Object v) {
        if (v == null)
            return null;
        if (v instanceof LocalTime lt)
            return lt.toString();
        if (v instanceof Time t)
            return t.toLocalTime().toString();
        if (v instanceof Timestamp ts)
            return ts.toLocalDateTime().toLocalTime().toString();
        return String.valueOf(v);
    }

    private String timestampStr(Object v) {
        if (v == null)
            return null;
        if (v instanceof LocalDateTime ldt)
            return ldt.toString();
        if (v instanceof Timestamp ts)
            return ts.toLocalDateTime().toString();
        return String.valueOf(v);
    }
}
