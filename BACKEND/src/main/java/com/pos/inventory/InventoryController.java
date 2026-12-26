package com.pos.inventory;

import com.pos.common.ApiResponse;
import com.pos.security.CurrentUserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/inventory")
@RequiredArgsConstructor
@Tag(name = "Inventory", description = "Quản lý tồn kho theo chi nhánh và điều chuyển hàng 2 bước")
public class InventoryController {

    private final InventoryService inventoryService;
    private final CurrentUserService currentUserService;

    @GetMapping
    @Operation(summary = "Tồn kho theo chi nhánh (mặc định chi nhánh đang đăng nhập; chỉ ADMIN xem chi nhánh khác)")
    public ResponseEntity<ApiResponse<List<Inventory>>> getByBranch(@RequestParam(required = false) Long branchId) {
        return ResponseEntity.ok(ApiResponse.ok(inventoryService.getInventoryByBranch(currentUserService.branchForRead(branchId, false))));
    }

    @GetMapping("/branch/{branchId}")
    @Operation(summary = "Lấy danh sách tồn kho theo Chi nhánh (Path Variable)")
    public ResponseEntity<ApiResponse<List<Inventory>>> getByBranchPath(@PathVariable Long branchId) {
        return ResponseEntity.ok(ApiResponse.ok(inventoryService.getInventoryByBranch(currentUserService.branchForRead(branchId, false))));
    }

    @GetMapping("/low-stock")
    @Operation(summary = "Lấy danh sách sản phẩm dưới ngưỡng an toàn (sắp hết hàng)")
    public ResponseEntity<ApiResponse<List<Inventory>>> getLowStock(@RequestParam(required = false) Long branchId) {
        return ResponseEntity.ok(ApiResponse.ok(inventoryService.getLowStockByBranch(currentUserService.branchForRead(branchId, false))));
    }

    @GetMapping("/product")
    @Operation(summary = "Xem chi tiết tồn kho của 1 sản phẩm tại chi nhánh")
    public ResponseEntity<ApiResponse<Inventory>> getInventory(
            @RequestParam Long productId,
            @RequestParam(required = false) Long branchId) {
        return ResponseEntity.ok(ApiResponse.ok(inventoryService.getInventory(productId, currentUserService.branchForRead(branchId, false))));
    }

    @GetMapping("/transfers")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
    @Operation(summary = "Danh sách phiếu điều chuyển kho (đang vận chuyển ưu tiên lên đầu)")
    public ResponseEntity<ApiResponse<List<StockTransfer>>> listTransfers(@RequestParam(required = false) Long branchId) {
        return ResponseEntity.ok(ApiResponse.ok(inventoryService.listTransfers(currentUserService.branchForRead(branchId, true))));
    }

    @PostMapping("/transfer")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
    @Operation(summary = "Bước 1: Xuất điều chuyển hàng sang chi nhánh khác (trừ kho A, chờ chi nhánh B xác nhận nhận)")
    public ResponseEntity<ApiResponse<StockTransfer>> transferStock(@Valid @RequestBody StockTransferRequest req) {
        req.setFromBranchId(currentUserService.branchForWrite(req.getFromBranchId()));
        req.setEmployeeId(currentUserService.getCurrentUser().getId());
        StockTransfer saved = inventoryService.transferStock(req);
        return ResponseEntity.ok(ApiResponse.ok("Đã xuất điều chuyển, đang chờ chi nhánh nhận xác nhận", saved));
    }

    @PostMapping("/transfers/{id}/receive")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
    @Operation(summary = "Bước 2: Chi nhánh B xác nhận nhận hàng điều chuyển (đủ hoặc thiếu; thiếu tự ghi hao hụt kiểm kê)")
    public ResponseEntity<ApiResponse<StockTransfer>> receiveTransfer(
            @PathVariable Long id,
            @RequestBody(required = false) InventoryService.ReceiveTransferRequest req) {
        StockTransfer saved = inventoryService.receiveTransfer(id, req, currentUserService.getCurrentUser());
        return ResponseEntity.ok(ApiResponse.ok("Đã xác nhận nhận hàng điều chuyển", saved));
    }

    @PostMapping("/transfers/{id}/cancel")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
    @Operation(summary = "Hủy phiếu điều chuyển đang vận chuyển (hoàn lại tồn kho về chi nhánh xuất)")
    public ResponseEntity<ApiResponse<StockTransfer>> cancelTransfer(@PathVariable Long id) {
        StockTransfer saved = inventoryService.cancelTransfer(id, currentUserService.getCurrentUser());
        return ResponseEntity.ok(ApiResponse.ok("Đã hủy phiếu điều chuyển và hoàn lại kho xuất", saved));
    }
}
