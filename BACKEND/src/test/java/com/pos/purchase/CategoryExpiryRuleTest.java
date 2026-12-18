package com.pos.purchase;

import com.pos.branch.Branch;
import com.pos.branch.BranchRepository;
import com.pos.common.BusinessException;
import com.pos.inventory.InventoryService;
import com.pos.product.Product;
import com.pos.product.ProductRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class CategoryExpiryRuleTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "Sữa & Bơ", "Sữa tươi", "Sữa chua", "Bánh kẹo", "Bánh quy", "Kẹo cứng", "Socola",
            "Nước giải khát", "Nước ngọt", "Bia & Nước có cồn", "Cà phê & Trà", "Mì ăn liền",
            "Gia vị & Dầu ăn", "Dầu ăn", "Nước mắm", "Thịt heo", "Cá, hải sản tươi",
            "Rau lá tươi", "Trái cây tươi", "Trứng gà, vịt, cút", "Gạo, nếp",
            "Hóa mỹ phẩm", "Dầu gội & Xả tóc", "Sữa tắm", "Kem đánh răng", "Nước rửa chén"
    })
    @DisplayName("Các danh mục thực phẩm, đồ uống, tươi sống, hóa mỹ phẩm bắt buộc có hạn sử dụng")
    void perishableAndFmcgCategoriesRequireExpiry(String category) {
        assertThat(CategoryExpiryRule.requiresExpiry(category)).isTrue();
        assertThatThrownBy(() -> CategoryExpiryRule.check("Sản phẩm mẫu", category, null))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getCode())
                .isEqualTo("EXPIRY_REQUIRED");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", "  ", "Khác", "Chưa phân loại",
            "Giấy vệ sinh & Khăn giấy", "Màng bọc & Túi rác",
            "Đồ gia dụng nhà bếp", "Văn phòng phẩm"
    })
    @DisplayName("Các danh mục vật dụng giấy/nilon/gia dụng hoặc chưa phân loại không bắt buộc hạn sử dụng")
    void nonPerishableCategoriesAllowNullExpiry(String category) {
        assertThat(CategoryExpiryRule.requiresExpiry(category)).isFalse();
        CategoryExpiryRule.check("Túi rác", category, null);
    }

    @Test
    @DisplayName("Nhập kho mặt hàng cần HSD mà bỏ trống hạn dùng thì bị từ chối với mã EXPIRY_REQUIRED")
    void stockInRejectsMissingExpiryForRequiredCategory() {
        StockInRepository stockIns = mock(StockInRepository.class);
        BranchRepository branches = mock(BranchRepository.class);
        SupplierRepository suppliers = mock(SupplierRepository.class);
        ProductRepository products = mock(ProductRepository.class);
        InventoryService inventory = mock(InventoryService.class);
        StockInService service = new StockInService(stockIns, branches, suppliers, products, inventory);

        when(branches.findById(1L)).thenReturn(Optional.of(Branch.builder().id(1L).build()));
        when(products.findById(10L)).thenReturn(Optional.of(
                Product.builder().id(10L).name("Sữa tươi Vinamilk 180ml").category("Sữa tươi").costPrice(BigDecimal.valueOf(6000)).build()));

        StockInRequest.Item item = new StockInRequest.Item();
        item.setProductId(10L);
        item.setQuantity(12);
        StockInRequest req = new StockInRequest();
        req.setBranchId(1L);
        req.setItems(List.of(item));

        assertThatThrownBy(() -> service.createStockIn(req, 1L))
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> {
                    assertThat(((BusinessException) e).getCode()).isEqualTo("EXPIRY_REQUIRED");
                    assertThat(e.getMessage()).contains("Sữa tươi");
                });
        verify(inventory, never()).addStockAtomic(anyLong(), anyLong(), anyInt());

        // Có hạn dùng hợp lệ thì nhập thành công
        item.setExpiryDate(LocalDate.now().plusDays(120));
        when(stockIns.save(any(StockIn.class))).thenAnswer(inv -> inv.getArgument(0));
        StockIn saved = service.createStockIn(req, 1L);
        assertThat(saved.getDetails().get(0).getExpiryDate()).isEqualTo(LocalDate.now().plusDays(120));
        verify(inventory).addStockAtomic(10L, 1L, 12);
    }
}
