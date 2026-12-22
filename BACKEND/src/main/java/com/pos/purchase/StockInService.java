package com.pos.purchase;

import org.springframework.beans.factory.annotation.Autowired;
import com.pos.audit.AuditService;
import com.pos.audit.AuditAction;
import com.pos.branch.Branch;
import com.pos.branch.BranchRepository;
import com.pos.common.BusinessException;
import com.pos.inventory.InventoryService;
import com.pos.product.Product;
import com.pos.product.ProductPriceHistoryService;
import com.pos.product.ProductRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class StockInService {

    private final StockInRepository stockInRepository;
    private final BranchRepository branchRepository;
    private final SupplierRepository supplierRepository;
    private final ProductRepository productRepository;
    private final InventoryService inventoryService;

    /** Nhật ký thao tác; để trống trong unit test dựng service bằng tay */
    @Autowired(required = false)
    private AuditService auditService;

    /** Lịch sử giá vốn & giá bán theo khoảng thời gian hiệu lực */
    @Autowired(required = false)
    private ProductPriceHistoryService priceHistoryService;

    private void audit(AuditAction action, String entityType, Object entityId, Long branchId, String summary) {
        if (auditService != null) auditService.log(action, entityType, entityId, branchId, summary);
    }

    public List<StockIn> getAllStockIn(Long branchId) {
        if (branchId != null) {
            return stockInRepository.findByBranchIdOrderByCreatedAtDesc(branchId);
        }
        return stockInRepository.findAllByOrderByCreatedAtDesc();
    }

    public StockIn getStockInById(Long id) {
        return stockInRepository.findById(id)
                .orElseThrow(() -> new BusinessException("STOCK_IN_NOT_FOUND", "Không tìm thấy phiếu nhập kho với ID: " + id));
    }

    /**
     * Phiếu nhập tự do ở trang Kho hàng (không theo đơn đặt hàng): bắt buộc chọn NCC và NCC phải bán danh mục của
     * mọi mặt hàng trong phiếu, cùng quy tắc với gửi đơn đặt hàng (SupplierCategoryRule).
     */
    @Transactional
    public StockIn createManualStockIn(StockInRequest req) {
        if (req.getSupplierId() == null) {
            throw new BusinessException("SUPPLIER_REQUIRED", "Chọn nhà cung cấp cho phiếu nhập");
        }
        // Gửi lại cùng mã sau khi mất phản hồi: trả phiếu đã tạo, không kiểm tra lại
        String rid = req.getClientRequestId() != null ? req.getClientRequestId().trim() : null;
        if (rid != null && !rid.isEmpty() && stockInRepository.findByClientRequestId(rid).isPresent()) {
            return createStockIn(req, null);
        }
        Supplier supplier = supplierRepository.findById(req.getSupplierId())
                .orElseThrow(() -> new BusinessException("SUPPLIER_NOT_FOUND", "Nhà cung cấp không tồn tại"));
        List<SupplierCategoryRule.Line> lines = new ArrayList<>();
        for (StockInRequest.Item item : req.getItems()) {
            Product p = productRepository.findById(item.getProductId())
                    .orElseThrow(() -> new BusinessException("PRODUCT_NOT_FOUND", "Sản phẩm không tồn tại: " + item.getProductId()));
            lines.add(new SupplierCategoryRule.Line(p.getName(), p.getCategory()));
        }
        SupplierCategoryRule.check(supplier, lines);
        return createStockIn(req, null);
    }

    @Transactional
    public StockIn createStockIn(StockInRequest req) {
        return createStockIn(req, null);
    }

    /**
     * Tạo phiếu nhập, cộng tồn và cập nhật giá vốn. purchaseOrderId khác null khi phiếu sinh ra từ nhận hàng theo
     * đơn đặt hàng, để lịch sử nhập truy ngược được về đơn gốc.
     */
    @Transactional
    public StockIn createStockIn(StockInRequest req, Long purchaseOrderId) {
        return saveStockIn(req, purchaseOrderId, null, true);
    }

    /**
     * Tạo phiếu nhập kho điều chỉnh tự động khi duyệt phiếu kiểm kê có mặt hàng đếm dư.
     * Không bắt buộc nhà cung cấp và giữ nguyên giá vốn danh mục sản phẩm hiện tại.
     */
    @Transactional
    public StockIn createAdjustmentStockIn(StockInRequest req, Long stockCountId) {
        return saveStockIn(req, null, stockCountId, false);
    }

    private StockIn saveStockIn(StockInRequest req, Long purchaseOrderId, Long stockCountId, boolean updateCatalogCost) {
        String clientRequestId = req.getClientRequestId() != null && !req.getClientRequestId().isBlank()
                ? req.getClientRequestId().trim() : null;
        if (clientRequestId != null) {
            // Gửi lại phiếu sau khi mất phản hồi hoặc bấm 2 lần: trả phiếu đã tạo, không cộng kho lần nữa
            StockIn existing = stockInRepository.findByClientRequestId(clientRequestId).orElse(null);
            if (existing != null) {
                if (!Objects.equals(existing.getEmployeeId(), req.getEmployeeId())) {
                    throw new BusinessException("DUPLICATE_REQUEST",
                            "Mã yêu cầu đã được dùng cho phiếu nhập khác", HttpStatus.CONFLICT);
                }
                return existing;
            }
        }

        Branch branch = branchRepository.findById(req.getBranchId())
                .orElseThrow(() -> new BusinessException("BRANCH_NOT_FOUND", "Chi nhánh không tồn tại"));

        Supplier supplier = null;
        if (req.getSupplierId() != null) {
            supplier = supplierRepository.findById(req.getSupplierId()).orElse(null);
        }

        StockIn stockIn = StockIn.builder()
                .branch(branch)
                .supplier(supplier)
                .purchaseOrderId(purchaseOrderId)
                .stockCountId(stockCountId)
                .employeeId(req.getEmployeeId())
                .note(req.getNote())
                .clientRequestId(clientRequestId)
                .totalCost(BigDecimal.ZERO)
                .details(new ArrayList<>())
                .build();

        BigDecimal totalCost = BigDecimal.ZERO;
        List<Product> costChangedProducts = new ArrayList<>();

        for (StockInRequest.Item itemReq : req.getItems()) {
            Product product = productRepository.findById(itemReq.getProductId())
                    .orElseThrow(() -> new BusinessException("PRODUCT_NOT_FOUND", "Sản phẩm không tồn tại: " + itemReq.getProductId()));

            BigDecimal unitCost = itemReq.getUnitCost() != null ? itemReq.getUnitCost() : product.getCostPrice();
            if (unitCost == null) {
                unitCost = BigDecimal.ZERO;
            }

            // 1. Kiểm tra quy tắc hạn sử dụng theo danh mục và tạo chi tiết phiếu nhập
            CategoryExpiryRule.check(product.getName(), product.getCategory(), itemReq.getExpiryDate());
            StockInDetail detail = StockInDetail.builder()
                    .stockIn(stockIn)
                    .product(product)
                    .quantity(itemReq.getQuantity())
                    .unitCost(unitCost)
                    .lotNumber(itemReq.getLotNumber() != null && !itemReq.getLotNumber().isBlank()
                            ? itemReq.getLotNumber().trim() : null)
                    .expiryDate(itemReq.getExpiryDate())
                    .build();

            stockIn.getDetails().add(detail);
            totalCost = totalCost.add(unitCost.multiply(BigDecimal.valueOf(itemReq.getQuantity())));

            // 2. Increment Stock in branch inventory atomically
            inventoryService.addStockAtomic(product.getId(), branch.getId(), itemReq.getQuantity());

            // 3. Update latest cost price on product catalog (bỏ qua với phiếu điều chỉnh dư kiểm kê)
            if (updateCatalogCost) {
                BigDecimal prevCost = product.getCostPrice();
                product.setCostPrice(unitCost);
                productRepository.save(product);
                if (prevCost == null || prevCost.compareTo(unitCost) != 0) {
                    costChangedProducts.add(product);
                }
            }
        }

        stockIn.setTotalCost(totalCost);
        StockIn saved = stockInRepository.save(stockIn);
        if (priceHistoryService != null) {
            for (Product p : costChangedProducts) {
                priceHistoryService.recordChange(p, p.getCostPrice(), p.getSalePrice(),
                        "STOCK_IN", "Cập nhật giá vốn từ phiếu nhập #" + saved.getId());
            }
        }
        String origin = purchaseOrderId != null
                ? " (đơn đặt #" + purchaseOrderId + ")"
                : (stockCountId != null ? " (điều chỉnh kiểm kê #" + stockCountId + ")" : "");
        audit(AuditAction.STOCK_IN, "STOCK_IN", saved.getId(), branch.getId(),
                "Phiếu nhập #" + saved.getId() + origin + ": " + saved.getDetails().size() + " mặt hàng, tổng " + AuditService.money(totalCost)
                        + (supplier != null ? " - NCC " + supplier.getName() : ""));
        return saved;
    }
}
