package com.pos.product;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ProductPriceHistoryServiceTest {

    @Test
    @DisplayName("Đổi giá: tự chốt effectiveTo cho dòng cũ và mở dòng mới với effectiveTo = null")
    void closesOldRecordAndOpensNewOnPriceChange() {
        ProductPriceHistoryRepository repo = mock(ProductPriceHistoryRepository.class);
        ProductRepository productRepo = mock(ProductRepository.class);
        ProductPriceHistoryService service = new ProductPriceHistoryService(repo, productRepo);

        Product milk = Product.builder().id(10L).name("Sữa tươi").barcode("893001")
                .costPrice(BigDecimal.valueOf(20000)).salePrice(BigDecimal.valueOf(25000)).build();
        ProductPriceHistory oldRow = ProductPriceHistory.builder()
                .id(1L).productId(10L)
                .costPrice(BigDecimal.valueOf(18000)).salePrice(BigDecimal.valueOf(22000))
                .effectiveFrom(LocalDateTime.now().minusDays(10))
                .effectiveTo(null)
                .source("INIT").build();

        when(repo.findFirstByProductIdAndEffectiveToIsNullOrderByEffectiveFromDesc(10L))
                .thenReturn(Optional.of(oldRow));

        service.recordChange(milk, BigDecimal.valueOf(20000), BigDecimal.valueOf(25000),
                "PRODUCT_UPDATE", "Điều chỉnh giá");

        assertThat(oldRow.getEffectiveTo()).isNotNull();
        ArgumentCaptor<ProductPriceHistory> captor = ArgumentCaptor.forClass(ProductPriceHistory.class);
        verify(repo, times(2)).save(captor.capture());
        ProductPriceHistory opened = captor.getAllValues().get(1);
        assertThat(opened.getCostPrice()).isEqualByComparingTo("20000");
        assertThat(opened.getSalePrice()).isEqualByComparingTo("25000");
        assertThat(opened.getEffectiveTo()).isNull();
        assertThat(opened.getSource()).isEqualTo("PRODUCT_UPDATE");
    }

    @Test
    @DisplayName("Không đổi giá vốn và giá bán thì không tạo dòng trùng")
    void skipsWhenPricesUnchanged() {
        ProductPriceHistoryRepository repo = mock(ProductPriceHistoryRepository.class);
        ProductRepository productRepo = mock(ProductRepository.class);
        ProductPriceHistoryService service = new ProductPriceHistoryService(repo, productRepo);

        Product milk = Product.builder().id(10L).costPrice(BigDecimal.valueOf(20000))
                .salePrice(BigDecimal.valueOf(25000)).build();
        ProductPriceHistory open = ProductPriceHistory.builder()
                .id(1L).productId(10L)
                .costPrice(new BigDecimal("20000.00")).salePrice(new BigDecimal("25000.00"))
                .effectiveTo(null).build();

        when(repo.findFirstByProductIdAndEffectiveToIsNullOrderByEffectiveFromDesc(10L))
                .thenReturn(Optional.of(open));

        service.recordChange(milk, BigDecimal.valueOf(20000), BigDecimal.valueOf(25000),
                "PRODUCT_UPDATE", "Sửa tên sản phẩm");

        verify(repo, never()).save(any());
    }
}
