package com.pos.purchase;

import com.pos.common.BusinessException;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Quy tắc bắt buộc Hạn sử dụng theo danh mục hàng hóa khi đưa hàng vào kho
 * (áp dụng thống nhất cho phiếu nhập tự do, nhận hàng từ đơn đặt NCC và phiếu nhập điều chỉnh dư kiểm kê).
 *
 * Hàng thực phẩm tươi sống, thực phẩm khô, sữa, bánh kẹo, đồ uống, gia vị và hóa mỹ phẩm bắt buộc có hạn sử dụng;
 * nhóm vật dụng tiêu hao / đồ gia dụng không hư hỏng (giấy vệ sinh, túi rác, màng bọc, đồ gia dụng...) hoặc hàng chưa
 * phân loại ("Khác") không bắt buộc hạn sử dụng.
 */
public final class CategoryExpiryRule {

    private static final Set<String> EXEMPT_EXACT = Set.of(
            "",
            "khác",
            "chưa phân loại",
            "chưa có danh mục",
            "giấy vệ sinh & khăn giấy",
            "màng bọc & túi rác"
    );

    private static final List<String> EXEMPT_KEYWORDS = List.of(
            "gia dụng",
            "dụng cụ",
            "văn phòng phẩm",
            "phụ kiện",
            "điện gia dụng",
            "túi rác",
            "màng bọc",
            "giấy vệ sinh",
            "khăn giấy khô"
    );

    private CategoryExpiryRule() {}

    /** Danh mục này có bắt buộc khai báo hạn sử dụng khi nhập kho hay không */
    public static boolean requiresExpiry(String category) {
        if (category == null) return false;
        String norm = category.trim().toLowerCase(Locale.ROOT);
        if (EXEMPT_EXACT.contains(norm)) return false;
        for (String kw : EXEMPT_KEYWORDS) {
            if (norm.contains(kw)) return false;
        }
        return true;
    }

    /** Kiểm tra hạn sử dụng hợp lệ cho một mặt hàng nhập kho */
    public static void check(String productName, String category, LocalDate expiryDate) {
        if (expiryDate != null && expiryDate.isBefore(LocalDate.now())) {
            throw new BusinessException("EXPIRY_IN_PAST",
                    productName + ": hạn sử dụng đã qua, không nhập hàng hết hạn");
        }
        if (expiryDate == null && requiresExpiry(category)) {
            throw new BusinessException("EXPIRY_REQUIRED",
                    productName + " (danh mục \"" + category.trim() + "\") bắt buộc nhập hạn sử dụng");
        }
    }
}
