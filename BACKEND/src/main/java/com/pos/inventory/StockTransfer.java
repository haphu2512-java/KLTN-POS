package com.pos.inventory;

import com.pos.stockcount.AdjustmentReason;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * Phiếu điều chuyển hàng giữa 2 chi nhánh (quy trình 2 bước):
 * 1. Chi nhánh A xuất chuyển: trừ kho A, status = IN_TRANSIT (chưa cộng kho B).
 * 2. Chi nhánh B xác nhận nhận: cộng đúng số thực nhận vào kho B, status = RECEIVED.
 *    Nếu nhận thiếu / hư hỏng giữa đường, phần chênh lệch được tự động ghi nhận vào hao hụt kiểm kê.
 * Mã client_request_id chặn việc trừ kho 2 lần khi gửi lại.
 */
@Entity
@Table(name = "stock_transfer", indexes = {
        @Index(name = "idx_stock_transfer_status", columnList = "status"),
        @Index(name = "idx_stock_transfer_from_branch", columnList = "from_branch_id"),
        @Index(name = "idx_stock_transfer_to_branch", columnList = "to_branch_id")
})
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class StockTransfer {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(name = "from_branch_id", nullable = false)
    private Long fromBranchId;

    @Column(name = "to_branch_id", nullable = false)
    private Long toBranchId;

    @Column(nullable = false)
    private Integer quantity;

    @Builder.Default
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private StockTransferStatus status = StockTransferStatus.IN_TRANSIT;

    @Column(name = "received_quantity")
    private Integer receivedQuantity;

    @Column(name = "employee_id")
    private Long employeeId;

    @Column(name = "received_by")
    private Long receivedBy;

    @Column(name = "received_at")
    private LocalDateTime receivedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "loss_reason", length = 20)
    private AdjustmentReason lossReason;

    @Column(name = "receive_note", length = 255)
    private String receiveNote;

    /** Phiếu kiểm kê hao hụt tự sinh khi chi nhánh nhận báo thiếu/hỏng */
    @Column(name = "stock_count_id")
    private Long stockCountId;

    @Column(length = 255)
    private String note;

    @Column(name = "client_request_id", length = 64, unique = true)
    private String clientRequestId;

    @Builder.Default
    @Column(name = "created_at")
    private LocalDateTime createdAt = LocalDateTime.now();

    @Transient
    private String productName;

    @Transient
    private String barcode;

    @Transient
    private String fromBranchName;

    @Transient
    private String toBranchName;

    @Transient
    private String employeeName;

    @Transient
    private String receivedByName;
}
