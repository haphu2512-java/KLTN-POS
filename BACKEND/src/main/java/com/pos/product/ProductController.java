package com.pos.product;

import com.pos.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.access.prepost.PreAuthorize;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/products")
@RequiredArgsConstructor
@Tag(name = "Products", description = "Quản lý danh mục sản phẩm và tra cứu mã vạch POS")
public class ProductController {

    private final ProductService productService;
    private final BarcodeSyncService barcodeSyncService;
    private final ProductPriceHistoryService priceHistoryService;

    @GetMapping
    @Operation(summary = "Lấy danh sách sản phẩm (hỗ trợ tìm kiếm theo tên, mã vạch hoặc lọc danh mục)")
    public ResponseEntity<ApiResponse<List<Product>>> getAll(
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String category) {
        return ResponseEntity.ok(ApiResponse.ok(productService.getAllProducts(search, category)));
    }

    @GetMapping("/price-history")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
    @Operation(summary = "Nhật ký thay đổi giá vốn và giá bán sản phẩm (từ ngày ... đến ngày ...)")
    public ResponseEntity<ApiResponse<List<ProductPriceHistory>>> priceHistory(
            @RequestParam(required = false) Long productId,
            @RequestParam(required = false) String keyword) {
        return ResponseEntity.ok(ApiResponse.ok(priceHistoryService.list(productId, keyword)));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Lấy chi tiết sản phẩm theo ID")
    public ResponseEntity<ApiResponse<Product>> getById(@PathVariable Long id) {
        return ResponseEntity.ok(ApiResponse.ok(productService.getProductById(id)));
    }

    @GetMapping("/barcode/{barcode}")
    @Operation(summary = "Tra cứu nhanh sản phẩm theo mã vạch Barcode (dùng cho đầu đọc POS)")
    public ResponseEntity<ApiResponse<Product>> getByBarcode(@PathVariable String barcode) {
        return ResponseEntity.ok(ApiResponse.ok(productService.getProductByBarcode(barcode)));
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
    @Operation(summary = "Tạo mới sản phẩm")
    public ResponseEntity<ApiResponse<Product>> create(@Valid @RequestBody ProductRequest req) {
        return ResponseEntity.ok(ApiResponse.ok("Tạo sản phẩm thành công", productService.createProduct(req)));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
    @Operation(summary = "Cập nhật sản phẩm")
    public ResponseEntity<ApiResponse<Product>> update(@PathVariable Long id, @Valid @RequestBody ProductRequest req) {
        return ResponseEntity.ok(ApiResponse.ok("Cập nhật sản phẩm thành công", productService.updateProduct(id, req)));
    }

    @PostMapping("/barcodes/sync")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Đồng bộ mã vạch: sản phẩm mang mã cũ không quét được được gán mã nội bộ 20 + ID + số kiểm tra")
    public ResponseEntity<ApiResponse<Map<String, Object>>> syncBarcodes() {
        return ResponseEntity.ok(ApiResponse.ok("Đồng bộ mã vạch thành công", barcodeSyncService.syncLegacyBarcodes()));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
    @Operation(summary = "Xóa sản phẩm (Soft delete)")
    public ResponseEntity<ApiResponse<Void>> delete(@PathVariable Long id) {
        productService.deleteProduct(id);
        return ResponseEntity.ok(ApiResponse.ok("Xóa sản phẩm thành công", null));
    }
}
