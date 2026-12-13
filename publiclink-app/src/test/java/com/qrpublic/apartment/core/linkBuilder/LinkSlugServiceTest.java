package com.qrpublic.apartment.core.linkBuilder;

import com.qrpublic.apartment.repository.SaleEnvironmentRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The slug is a public capability: it must be URL-safe, readable, stable in
 * shape, and unique. These tests pin the parts a refactor could silently
 * change.
 */
@ExtendWith(MockitoExtension.class)
class LinkSlugServiceTest {

    @Mock
    private SaleEnvironmentRepository saleEnvironmentRepository;

    @InjectMocks
    private LinkSlugService linkSlugService;

    @Test
    void stripsVietnameseDiacriticsAndKeepsWords() {
        assertThat(linkSlugService.slugify("Nguyễn Văn An", 4)).isEqualTo("nguyen-van-an");
        assertThat(linkSlugService.slugify("Đỗ Thị Hồng", 4)).isEqualTo("do-thi-hong");
    }

    @Test
    void dropsSymbolsAndCapsTheWordCount() {
        assertThat(linkSlugService.slugify("Yoga   Khóa 3: buổi tối!", 3))
                .isEqualTo("yoga-khoa-3");
        assertThat(linkSlugService.slugify(null, 4)).isEmpty();
        assertThat(linkSlugService.slugify("   ", 4)).isEmpty();
    }

    @Test
    void keepsEachPartUnderTheCharacterCap() {
        String part = linkSlugService.slugify("a".repeat(60), 4);
        assertThat(part).hasSize(40);
    }

    @Test
    void mintsSellerNameProductWordsAndRandomCode() {
        when(saleEnvironmentRepository.existsBySlug(anyString())).thenReturn(false);

        String slug = linkSlugService.mintSlug("Nguyễn Văn An", "Yoga Khóa 3 tháng");

        assertThat(slug).matches("nguyen-van-an-yoga-khoa-3-thang-[a-z0-9]{8}");
    }

    @Test
    void fallsBackToSellerNameAloneWhenThereIsNoProduct() {
        when(saleEnvironmentRepository.existsBySlug(anyString())).thenReturn(false);

        assertThat(linkSlugService.mintSlug("Nguyễn Văn An", null))
                .matches("nguyen-van-an-[a-z0-9]{8}");
    }

    @Test
    void retriesTheCodeOnCollision() {
        when(saleEnvironmentRepository.existsBySlug(anyString())).thenReturn(true, false);

        String slug = linkSlugService.mintSlug("An", "Yoga");

        verify(saleEnvironmentRepository, times(2)).existsBySlug(anyString());
        assertThat(slug).matches("an-yoga-[a-z0-9]{8}");
    }

    @Test
    void buildsTheShortLinkPathFromTheSlug() {
        assertThat(LinkBuilder.buildShortLink("nguyen-van-an-yoga-ab12cd34"))
                .isEqualTo("/s/nguyen-van-an-yoga-ab12cd34");
    }
}
