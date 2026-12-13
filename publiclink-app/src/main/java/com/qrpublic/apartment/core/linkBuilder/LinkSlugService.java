package com.qrpublic.apartment.core.linkBuilder;

import com.qrpublic.apartment.repository.SaleEnvironmentRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.text.Normalizer;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Builds the stable, human-readable slug behind the buyer-facing short link.
 *
 * <p>
 * Shape: {@code <seller-name>-<product-words>-<random-code>}, e.g.
 * {@code nguyen-van-an-yoga-khoa-3-k9xf2mpq}. The slug must be a valid URL path
 * segment on its own: lowercase ASCII letters, digits and single hyphens only
 * (RFC 3986 unreserved characters, no percent-encoding and no diacritics), at
 * most {@link #MAX_SLUG_CHARS} characters.
 *
 * <p>
 * The trailing random code is the capability: the slug is the shareable
 * address, and it must not be guessable or enumerable. Eight characters of a
 * 36-symbol alphabet give ~41 bits of entropy, and the token itself never
 * leaves the server, so a scanner can neither derive nor brute-force a link.
 */
@Slf4j
@Service
public class LinkSlugService {

    /** Words kept from the seller name. Vietnamese names fit in four. */
    private static final int MAX_SELLER_WORDS = 4;
    /** Words kept from the product title: "some words", not the whole ad copy. */
    private static final int MAX_PRODUCT_WORDS = 4;
    private static final int MAX_PART_CHARS = 40;
    private static final int MAX_SLUG_CHARS = 160;

    private static final int CODE_LENGTH = 8;
    private static final String CODE_ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789";
    /** A collision on 8 symbols is already improbable; give up and widen. */
    private static final int MAX_MINT_ATTEMPTS = 5;

    private final SecureRandom random = new SecureRandom();

    @Autowired
    private SaleEnvironmentRepository saleEnvironmentRepository;

    /**
     * Slug for one environment. Minted once and stored forever: the JWT may be
     * re-minted (extend, reactivate) but the shared slug must stay valid.
     *
     * @param sellerName  seller display name; the username is an acceptable
     *                    fallback when no display name is at hand
     * @param productName title of the environment's first product, may be null
     * @return a slug that is unique among the stored environments
     */
    public String mintSlug(String sellerName, String productName) {
        final String base = joinedBase(sellerName, productName);
        for (int attempt = 0; attempt < MAX_MINT_ATTEMPTS; attempt++) {
            final String candidate = capLength(base + "-" + newCode());
            if (!saleEnvironmentRepository.existsBySlug(candidate)) {
                return candidate;
            }
            log.info("Slug [{}] already taken, minting another code", candidate);
        }
        // Five 8-symbol collisions in a row: widen the code instead of looping.
        return capLength(base + "-" + newCode() + newCode());
    }

    /**
     * URL-safe form of a display string: diacritics stripped (Nguyễn -> nguyen),
     * lowercase, words joined by single hyphens, trailing/leading hyphens
     * removed, at most {@code maxWords} words and {@link #MAX_PART_CHARS}
     * characters.
     */
    public String slugify(String value, int maxWords) {
        if (value == null || value.isBlank()) {
            return "";
        }
        String ascii = Normalizer.normalize(value, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        // đ/Đ does not decompose under NFD; transliterate it explicitly.
        ascii = ascii.replace('đ', 'd').replace('Đ', 'D');
        String[] words = ascii.toLowerCase(Locale.ROOT).split("[^a-z0-9]+");

        StringBuilder slug = new StringBuilder();
        int used = 0;
        for (String word : words) {
            if (word.isEmpty()) {
                continue;
            }
            if (maxWords > 0 && used >= maxWords) {
                break;
            }
            String candidate = word.length() > MAX_PART_CHARS ? word.substring(0, MAX_PART_CHARS) : word;
            if (!slug.isEmpty() && slug.length() + 1 + candidate.length() > MAX_PART_CHARS) {
                break;
            }
            if (!slug.isEmpty()) {
                slug.append('-');
            }
            slug.append(candidate);
            used++;
        }
        return slug.toString();
    }

    /** Random lowercase alphanumeric code; the unguessable half of the slug. */
    public String newCode() {
        StringBuilder code = new StringBuilder(CODE_LENGTH);
        for (int i = 0; i < CODE_LENGTH; i++) {
            code.append(CODE_ALPHABET.charAt(random.nextInt(CODE_ALPHABET.length())));
        }
        return code.toString();
    }

    private String joinedBase(String sellerName, String productName) {
        final String parts = Stream.of(
                slugify(sellerName, MAX_SELLER_WORDS),
                slugify(productName, MAX_PRODUCT_WORDS))
                .filter(part -> !part.isEmpty())
                .collect(Collectors.joining("-"));
        return parts.isEmpty() ? "link" : parts;
    }

    private String capLength(String slug) {
        return slug.length() > MAX_SLUG_CHARS ? slug.substring(0, MAX_SLUG_CHARS) : slug;
    }
}
