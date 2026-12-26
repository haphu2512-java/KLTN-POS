package com.pos.sale;

import com.pos.common.ApiResponse;
import com.pos.security.CurrentUserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.util.List;

@RestController
@RequestMapping("/api/invoices")
@RequiredArgsConstructor
@Tag(name = "Invoices & Sales", description = "Quản lý hóa đơn bán lẻ POS và thanh toán tại quầy")
public class InvoiceController {

    private final InvoiceService invoiceService;
    private final CurrentUserService currentUserService;

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
    @Operation(summary = "Danh sách hóa đơn (phân trang hoặc tất cả). ADMIN lọc chi nhánh bất kỳ, vai trò khác chỉ chi nhánh đang đăng nhập")
    public ResponseEntity<ApiResponse<?>> getAll(
            @RequestParam(required = false) Long branchId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        branchId = currentUserService.branchForRead(branchId, true);
        if (page != null && size != null) {
            Pageable pageable = PageRequest.of(Math.max(0, page), Math.max(1, size));
            return ResponseEntity.ok(ApiResponse.ok(invoiceService.getInvoices(branchId, pageable)));
        }
        return ResponseEntity.ok(ApiResponse.ok(invoiceService.getAllInvoices(branchId)));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER', 'STAFF')")
    @Operation(summary = "Xem chi tiết hóa đơn theo ID. ADMIN mọi hóa đơn, MANAGER hóa đơn chi nhánh đang đăng nhập, STAFF hóa đơn trong ca của mình")
    public ResponseEntity<ApiResponse<Invoice>> getById(@PathVariable Long id) {
        return ResponseEntity.ok(ApiResponse.ok(invoiceService.getInvoiceForViewer(id, currentUserService.getCurrentUser())));
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER', 'STAFF')")
    @Operation(summary = "Tạo hóa đơn thanh toán (tự động kiểm tra và trừ tồn kho nguyên tử)")
    public ResponseEntity<ApiResponse<Invoice>> create(@Valid @RequestBody InvoiceRequest req) {
        Invoice invoice = invoiceService.createInvoice(req, currentUserService.getCurrentUser());
        return ResponseEntity.ok(ApiResponse.ok("Tạo hóa đơn thành công", invoice));
    }

    @GetMapping("/{id}/return-info")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER', 'STAFF')")
    @Operation(summary = "Thông tin hoàn trả: hóa đơn, các phiếu đã hoàn, hạn đổi trả. Thu ngân tra được hóa đơn cùng chi nhánh còn hạn đổi trả")
    public ResponseEntity<ApiResponse<InvoiceService.ReturnInfo>> returnInfo(@PathVariable Long id) {
        return ResponseEntity.ok(ApiResponse.ok(invoiceService.getReturnInfo(id, currentUserService.getCurrentUser())));
    }

    @PostMapping("/{id}/returns")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER', 'STAFF')")
    @Operation(summary = "Hoàn trả từng món / một phần số lượng (items rỗng = trả hết). "
            + "restock=false (hàng hỏng/hết hạn) sẽ không cộng tồn bán và tự ghi phiếu hao hụt kiểm kê. "
            + "Thu ngân cần approvalToken từ /api/approvals/refund")
    public ResponseEntity<ApiResponse<InvoiceService.ReturnResult>> createReturn(@PathVariable Long id,
                                                                                @RequestBody ReturnRequest req) {
        InvoiceService.ReturnResult result = invoiceService.createReturn(id, req.items(), req.reason(),
                req.approvalToken(), req.restock(), req.lossReason(), currentUserService.getCurrentUser());
        return ResponseEntity.ok(ApiResponse.ok("Đã hoàn trả", result));
    }

    public record ReturnRequest(java.util.List<InvoiceService.ReturnLine> items, String reason, String approvalToken,
                                Boolean restock, com.pos.stockcount.AdjustmentReason lossReason) {
        public ReturnRequest(java.util.List<InvoiceService.ReturnLine> items, String reason, String approvalToken) {
            this(items, reason, approvalToken, null, null);
        }
    }

    @PostMapping("/{id}/refund")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
    @Operation(summary = "Hoàn trả hàng / Hủy hóa đơn (tự động hoàn kho nguyên tử và thu hồi điểm)")
    public ResponseEntity<ApiResponse<Invoice>> refund(
            @PathVariable Long id,
            @RequestBody(required = false) java.util.Map<String, String> body) {
        String reason = body != null ? body.get("reason") : null;
        Invoice refunded = invoiceService.refundInvoice(id, reason, currentUserService.getCurrentUser());
        return ResponseEntity.ok(ApiResponse.ok("Hoàn trả hàng thành công", refunded));
    }
}
