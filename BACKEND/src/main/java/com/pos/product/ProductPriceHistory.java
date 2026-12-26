package com.pos.product;

import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Lịch sử thay đổi giá vốn và giá bán của từng sản phẩm theo khoảng thời gian hiệu lực.
 * Khi giá đổi, bản ghi cũ được chốt effectiveTo = thời điểm đổi và mở bản ghi mới với effectiveTo = null (hiện tại).
 */
@Entity
@Table(name = "product_price_history", indexes = {
        @Index(name = "idx_price_hist_product", columnList = "product_id"),
        @Index(name = "idx_price_hist_effective_from", columnList = "effective_from"),
        @Index(name = "idx_price_hist_open", columnList = "product_id,effective_to")
})
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProductPriceHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(name = "cost_price", precision = 14, scale = 2)
    @JsonSerialize(using = CostPriceSerializer.class)
    private BigDecimal costPrice;

    @Column(name = "sale_price", nullable = false, precision = 14, scale = 2)
    private BigDecimal salePrice;

    @Column(name = "effective_from", nullable = false)
    private LocalDateTime effectiveFrom;

    /** null = đang áp dụng cho đến hiện tại */
    @Column(name = "effective_to")
    private LocalDateTime effectiveTo;

    /** INIT | PRODUCT_CREATE | PRODUCT_UPDATE | STOCK_IN */
    @Column(nullable = false, length = 40)
    private String source;

    @Column(name = "changed_by")
    private Long changedBy;

    @Column(name = "changed_by_name", length = 100)
    private String changedByName;

    @Column(length = 255)
    private String note;

    @Transient
    private String productName;

    @Transient
    private String barcode;

    @Transient
    private String unit;
}
