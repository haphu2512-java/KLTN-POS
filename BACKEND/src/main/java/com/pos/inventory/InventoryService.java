package com.pos.inventory;

import com.pos.audit.AuditAction;
import com.pos.audit.AuditService;
import com.pos.branch.Branch;
import com.pos.branch.BranchRepository;
import com.pos.common.BusinessException;
import com.pos.product.Product;
import com.pos.product.ProductRepository;
import com.pos.stockcount.AdjustmentReason;
import com.pos.stockcount.StockCount;
import com.pos.stockcount.StockCountLine;
import com.pos.stockcount.StockCountRepository;
import com.pos.stockcount.StockCountStatus;
import com.pos.user.Role;
import com.pos.user.User;
import com.pos.user.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

@Service
@RequiredArgsConstructor
@Slf4j
public class InventoryService {

    private final InventoryRepository inventoryRepository;
    private final ProductRepository productRepository;
    private final BranchRepository branchRepository;
    private final StockTransferRepository stockTransferRepository;
    private final StockCountRepository stockCountRepository;
    private final UserRepository userRepository;
    private final SimpMessagingTemplate messagingTemplate;

    /** Nhật ký thao tác; để trống trong unit test dựng service bằng tay */
    @Autowired(required = false)
    private AuditService auditService;

    public record ReceiveTransferRequest(Integer receivedQuantity, AdjustmentReason lossReason, String note) {}

    private void audit(AuditAction action, String entityType, Object entityId, Long branchId, String summary) {
        if (auditService != null) auditService.log(action, entityType, entityId, branchId, summary);
    }

    public List<Inventory> getInventoryByBranch(Long branchId) {
        return inventoryRepository.findByBranchId(branchId);
    }

    public List<Inventory> getLowStockByBranch(Long branchId) {
        return inventoryRepository.findLowStockByBranchId(branchId);
    }

    public Inventory getInventory(Long productId, Long branchId) {
        return inventoryRepository.findByProductIdAndBranchId(productId, branchId)
                .orElseGet(() -> {
                    Product product = productRepository.findById(productId)
                            .orElseThrow(() -> new BusinessException("PRODUCT_NOT_FOUND", "Sản phẩm không tồn tại"));
                    Branch branch = branchRepository.findById(branchId)
                            .orElseThrow(() -> new BusinessException("BRANCH_NOT_FOUND", "Chi nhánh không tồn tại"));

                    Inventory inv = Inventory.builder()
                            .product(product)
                            .branch(branch)
                            .quantity(0)
                            .minThreshold(5)
                            .build();
                    return inventoryRepository.save(inv);
                });
    }

    /** Điều chỉnh tồn theo chênh lệch kiểm kê (delta âm là hao hụt); tạo dòng tồn nếu chưa có */
    @Transactional
    public void adjustStockAtomic(Long productId, Long branchId, int delta) {
        if (delta == 0) return;
        getInventory(productId, branchId);
        inventoryRepository.adjustStockAtomic(productId, branchId, delta);
        notifyInventoryUpdate(branchId, productId);
    }

    @Transactional
    public void deductStockAtomic(Long productId, Long branchId, int qty) {
        int updatedRows = inventoryRepository.decrementStockAtomic(productId, branchId, qty);
        if (updatedRows == 0) {
            Product product = productRepository.findById(productId).orElse(null);
            String prodName = product != null ? product.getName() : ("ID: " + productId);
            throw new BusinessException("INSUFFICIENT_STOCK", "Không đủ tồn kho cho sản phẩm: " + prodName);
        }
        notifyInventoryUpdate(branchId, productId);
    }

    @Transactional
    public void addStockAtomic(Long productId, Long branchId, int qty) {
        // Ensure inventory record exists
        getInventory(productId, branchId);
        inventoryRepository.incrementStockAtomic(productId, branchId, qty);
        notifyInventoryUpdate(branchId, productId);
    }

    /** Danh sách phiếu điều chuyển liên quan tới chi nhánh (đang vận chuyển ưu tiên lên đầu) */
    @Transactional(readOnly = true)
    public List<StockTransfer> listTransfers(Long branchId) {
        List<StockTransfer> list = stockTransferRepository.findRecent(branchId, PageRequest.of(0, 100));
        enrichTransfers(list);
        return list;
    }

    /**
     * Bước 1 — Chi nhánh A xuất điều chuyển:
     * Trừ tồn kho nguyên tử tại chi nhánh A và tạo phiếu trạng thái IN_TRANSIT (chưa cộng kho chi nhánh B).
     * Chi nhánh B phải kiểm đếm và xác nhận nhận hàng qua {@link #receiveTransfer}.
     */
    @Transactional
    public StockTransfer transferStock(StockTransferRequest req) {
        if (req.getFromBranchId().equals(req.getToBranchId())) {
            throw new BusinessException("INVALID_TRANSFER", "Chi nhánh xuất và chi nhánh nhận không được trùng nhau");
        }

        String clientRequestId = req.getClientRequestId() != null && !req.getClientRequestId().isBlank()
                ? req.getClientRequestId().trim() : null;
        if (clientRequestId != null) {
            // Gửi lại sau khi mất phản hồi hoặc bấm 2 lần: trả phiếu cũ, không trừ kho lần hai
            StockTransfer existing = stockTransferRepository.findByClientRequestId(clientRequestId).orElse(null);
            if (existing != null) {
                if (!Objects.equals(existing.getEmployeeId(), req.getEmployeeId())) {
                    throw new BusinessException("DUPLICATE_REQUEST",
                            "Mã yêu cầu đã được dùng cho lần điều chuyển khác", HttpStatus.CONFLICT);
                }
                enrichTransfers(List.of(existing));
                return existing;
            }
        }

        // 1. Trừ tồn kho tại chi nhánh xuất (chưa cộng kho chi nhánh nhận cho tới khi B xác nhận)
        deductStockAtomic(req.getProductId(), req.getFromBranchId(), req.getQuantity());

        // 2. Lưu phiếu điều chuyển trạng thái IN_TRANSIT
        StockTransfer saved = stockTransferRepository.save(StockTransfer.builder()
                .productId(req.getProductId())
                .fromBranchId(req.getFromBranchId())
                .toBranchId(req.getToBranchId())
                .quantity(req.getQuantity())
                .status(StockTransferStatus.IN_TRANSIT)
                .employeeId(req.getEmployeeId())
                .note(StringUtils.hasText(req.getNote()) ? req.getNote().trim() : null)
                .clientRequestId(clientRequestId)
                .createdAt(LocalDateTime.now())
                .build());
        audit(AuditAction.STOCK_TRANSFER, "STOCK_TRANSFER", saved.getId(), req.getFromBranchId(),
                "Xuất điều chuyển #" + saved.getId() + ": " + req.getQuantity() + " SP #" + req.getProductId()
                        + " từ chi nhánh " + req.getFromBranchId() + " sang " + req.getToBranchId() + " (đang vận chuyển)");
        enrichTransfers(List.of(saved));
        return saved;
    }

    /**
     * Bước 2 — Chi nhánh B xác nhận nhận hàng điều chuyển:
     * Cộng đúng số thực nhận vào kho B. Nếu thiếu/hư hỏng giữa đường, bắt buộc ghi lý do và
     * tự động lập phiếu kiểm kê xuất hao hụt (APPROVED) cho phần chênh lệch.
     */
    @Transactional
    public StockTransfer receiveTransfer(Long id, ReceiveTransferRequest req, User actor) {
        StockTransfer t = stockTransferRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new BusinessException("TRANSFER_NOT_FOUND", "Không tìm thấy phiếu điều chuyển", HttpStatus.NOT_FOUND));
        if (actor.getRole() != Role.ADMIN && !Objects.equals(t.getToBranchId(), actor.getCurrentBranchId())) {
            throw new BusinessException("BRANCH_FORBIDDEN",
                    "Chỉ chi nhánh nhận (" + t.getToBranchId() + ") mới được xác nhận nhận phiếu này", HttpStatus.FORBIDDEN);
        }
        if (t.getStatus() != StockTransferStatus.IN_TRANSIT) {
            throw new BusinessException("TRANSFER_CLOSED", "Phiếu điều chuyển đã nhận hoặc đã hủy", HttpStatus.CONFLICT);
        }

        int sentQty = t.getQuantity();
        int receivedQty = req != null && req.receivedQuantity() != null ? req.receivedQuantity() : sentQty;
        if (receivedQty < 0 || receivedQty > sentQty) {
            throw new BusinessException("INVALID_RECEIVE_QTY",
                    "Số lượng thực nhận phải từ 0 đến " + sentQty);
        }

        int shortage = sentQty - receivedQty;
        AdjustmentReason lossReason = null;
        if (shortage > 0) {
            lossReason = req != null ? req.lossReason() : null;
            if (lossReason == null) {
                throw new BusinessException("ADJUST_REASON_REQUIRED",
                        "Nhận thiếu " + shortage + " sản phẩm, vui lòng chọn lý do chênh lệch");
            }
        }

        if (receivedQty > 0) {
            addStockAtomic(t.getProductId(), t.getToBranchId(), receivedQty);
        }

        LocalDateTime now = LocalDateTime.now();
        t.setStatus(StockTransferStatus.RECEIVED);
        t.setReceivedQuantity(receivedQty);
        t.setReceivedBy(actor.getId());
        t.setReceivedAt(now);
        t.setLossReason(lossReason);
        t.setReceiveNote(req != null && StringUtils.hasText(req.note()) ? req.note().trim() : null);

        if (shortage > 0) {
            Product prod = productRepository.findById(t.getProductId()).orElse(null);
            BigDecimal unitCost = prod != null && prod.getCostPrice() != null ? prod.getCostPrice() : BigDecimal.ZERO;
            BigDecimal variance = unitCost.multiply(BigDecimal.valueOf(shortage)).negate();
            String prodName = prod != null ? prod.getName() : ("SP #" + t.getProductId());
            StockCount sc = StockCount.builder()
                    .branchId(t.getToBranchId())
                    .status(StockCountStatus.APPROVED)
                    .note(truncate("Hao hụt điều chuyển #" + t.getId()
                            + " (CN " + t.getFromBranchId() + " → CN " + t.getToBranchId() + ")"
                            + (t.getReceiveNote() != null ? " - " + t.getReceiveNote() : ""), 255))
                    .createdBy(actor.getId())
                    .createdAt(now)
                    .submittedAt(now)
                    .approvedBy(actor.getId())
                    .approvedAt(now)
                    .varianceValue(variance)
                    .lines(new ArrayList<>())
                    .build();
            sc.getLines().add(StockCountLine.builder()
                    .stockCount(sc)
                    .productId(t.getProductId())
                    .productName(prodName)
                    .barcode(prod != null ? prod.getBarcode() : null)
                    .systemQty(shortage)
                    .countedQty(0)
                    .reason(lossReason)
                    .unitCost(unitCost)
                    .build());
            StockCount savedSc = stockCountRepository.save(sc);
            if (savedSc != null) {
                t.setStockCountId(savedSc.getId());
                audit(AuditAction.STOCK_ADJUSTMENT, "STOCK_COUNT", savedSc.getId(), t.getToBranchId(),
                        "Hao hụt tự động từ điều chuyển #" + t.getId() + ": " + prodName + " -" + shortage
                                + " (" + lossReason.getLabel() + ") - giá trị " + AuditService.money(variance));
            }
        }

        StockTransfer saved = stockTransferRepository.save(t);
        audit(AuditAction.STOCK_TRANSFER, "STOCK_TRANSFER", saved.getId(), t.getToBranchId(),
                "Nhận điều chuyển #" + saved.getId() + ": thực nhận " + receivedQty + "/" + sentQty
                        + " SP #" + t.getProductId()
                        + (shortage > 0 ? " (thiếu " + shortage + " - " + lossReason.getLabel() + ")" : " (nhận đủ)"));
        enrichTransfers(List.of(saved));
        return saved;
    }

    /** Hủy phiếu điều chuyển khi còn đang vận chuyển (IN_TRANSIT): hoàn lại tồn kho về chi nhánh xuất */
    @Transactional
    public StockTransfer cancelTransfer(Long id, User actor) {
        StockTransfer t = stockTransferRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new BusinessException("TRANSFER_NOT_FOUND", "Không tìm thấy phiếu điều chuyển", HttpStatus.NOT_FOUND));
        if (actor.getRole() != Role.ADMIN && !Objects.equals(t.getFromBranchId(), actor.getCurrentBranchId())) {
            throw new BusinessException("BRANCH_FORBIDDEN",
                    "Chỉ chi nhánh xuất (" + t.getFromBranchId() + ") mới được hủy phiếu này", HttpStatus.FORBIDDEN);
        }
        if (t.getStatus() != StockTransferStatus.IN_TRANSIT) {
            throw new BusinessException("TRANSFER_CLOSED", "Chỉ hủy được phiếu đang vận chuyển", HttpStatus.CONFLICT);
        }

        addStockAtomic(t.getProductId(), t.getFromBranchId(), t.getQuantity());
        t.setStatus(StockTransferStatus.CANCELLED);
        t.setReceivedBy(actor.getId());
        t.setReceivedAt(LocalDateTime.now());
        StockTransfer saved = stockTransferRepository.save(t);
        audit(AuditAction.STOCK_TRANSFER, "STOCK_TRANSFER", saved.getId(), t.getFromBranchId(),
                "Hủy điều chuyển #" + saved.getId() + ": hoàn lại " + t.getQuantity() + " SP #" + t.getProductId()
                        + " về chi nhánh " + t.getFromBranchId());
        enrichTransfers(List.of(saved));
        return saved;
    }

    private void enrichTransfers(List<StockTransfer> list) {
        if (list.isEmpty()) return;
        Set<Long> productIds = new HashSet<>();
        Set<Long> branchIds = new HashSet<>();
        Set<Long> userIds = new HashSet<>();
        for (StockTransfer t : list) {
            if (t.getProductId() != null) productIds.add(t.getProductId());
            if (t.getFromBranchId() != null) branchIds.add(t.getFromBranchId());
            if (t.getToBranchId() != null) branchIds.add(t.getToBranchId());
            if (t.getEmployeeId() != null) userIds.add(t.getEmployeeId());
            if (t.getReceivedBy() != null) userIds.add(t.getReceivedBy());
        }
        Map<Long, Product> products = new HashMap<>();
        if (!productIds.isEmpty()) productRepository.findAllById(productIds).forEach(p -> products.put(p.getId(), p));
        Map<Long, String> branches = new HashMap<>();
        if (!branchIds.isEmpty()) branchRepository.findAllById(branchIds).forEach(b -> branches.put(b.getId(), b.getName()));
        Map<Long, String> users = new HashMap<>();
        if (!userIds.isEmpty()) {
            userRepository.findAllById(userIds).forEach(u ->
                    users.put(u.getId(), u.getFullName() != null && !u.getFullName().isBlank() ? u.getFullName() : u.getUsername()));
        }
        for (StockTransfer t : list) {
            Product p = products.get(t.getProductId());
            if (p != null) {
                t.setProductName(p.getName());
                t.setBarcode(p.getBarcode());
            }
            t.setFromBranchName(branches.get(t.getFromBranchId()));
            t.setToBranchName(branches.get(t.getToBranchId()));
            t.setEmployeeName(t.getEmployeeId() != null ? users.get(t.getEmployeeId()) : null);
            t.setReceivedByName(t.getReceivedBy() != null ? users.get(t.getReceivedBy()) : null);
        }
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    private void notifyInventoryUpdate(Long branchId, Long productId) {
        try {
            // Gửi kèm tồn mới để POS và trang Kho cập nhật ngay, không phải tải lại
            Integer quantity = inventoryRepository.findQuantity(productId, branchId);
            Map<String, Object> payload = new HashMap<>(Map.of("branchId", branchId, "productId", productId));
            if (quantity != null) payload.put("newQuantity", quantity);
            messagingTemplate.convertAndSend("/topic/inventory-updates", payload);
        } catch (Exception e) {
            log.warn("WS notify failed branchId={} productId={}: {}", branchId, productId, e.getMessage());
        }
    }
}
