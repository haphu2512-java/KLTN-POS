package com.pos.product;

import com.pos.security.CurrentUserService;
import com.pos.user.User;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ProductPriceHistoryService {

    private final ProductPriceHistoryRepository repository;
    private final ProductRepository productRepository;

    @Autowired(required = false)
    private CurrentUserService currentUserService;

    /**
     * Ghi nhận mốc giá mới nếu giá vốn hoặc giá bán thực sự thay đổi so với mốc đang mở (effectiveTo == null).
     * Mốc cũ tự động được chốt effectiveTo = thời điểm đổi.
     */
    @Transactional
    public void recordChange(Product product, BigDecimal newCost, BigDecimal newSale, String source, String note) {
        if (product == null || product.getId() == null || newSale == null) return;
        LocalDateTime now = LocalDateTime.now();

        ProductPriceHistory open = repository
                .findFirstByProductIdAndEffectiveToIsNullOrderByEffectiveFromDesc(product.getId())
                .orElse(null);

        if (open != null && samePrice(open.getCostPrice(), newCost) && samePrice(open.getSalePrice(), newSale)) {
            return;
        }
        if (open != null) {
            open.setEffectiveTo(now);
            repository.save(open);
        }

        Long actorId = null;
        String actorName = null;
        if (currentUserService != null) {
            try {
                User actor = currentUserService.getCurrentUser();
                if (actor != null) {
                    actorId = actor.getId();
                    actorName = StringUtils.hasText(actor.getFullName()) ? actor.getFullName() : actor.getUsername();
                }
            } catch (Exception ignored) {
                // Job nền hoặc context không có phiên đăng nhập
            }
        }

        repository.save(ProductPriceHistory.builder()
                .productId(product.getId())
                .costPrice(newCost)
                .salePrice(newSale)
                .effectiveFrom(now)
                .effectiveTo(null)
                .source(source)
                .changedBy(actorId)
                .changedByName(actorName)
                .note(truncate(note, 255))
                .build());
    }

    @Transactional(readOnly = true)
    public List<ProductPriceHistory> list(Long productId, String keyword) {
        String kw = StringUtils.hasText(keyword) ? keyword.trim() : null;
        List<ProductPriceHistory> rows = repository.search(productId, kw, PageRequest.of(0, 200));
        if (rows.isEmpty()) return rows;

        Set<Long> productIds = rows.stream().map(ProductPriceHistory::getProductId).collect(Collectors.toSet());
        Map<Long, Product> products = new HashMap<>();
        productRepository.findAllById(productIds).forEach(p -> products.put(p.getId(), p));
        for (ProductPriceHistory h : rows) {
            Product p = products.get(h.getProductId());
            if (p != null) {
                h.setProductName(p.getName());
                h.setBarcode(p.getBarcode());
                h.setUnit(p.getUnit());
            }
        }
        return rows;
    }

    private static boolean samePrice(BigDecimal a, BigDecimal b) {
        if (a == null && b == null) return true;
        if (a == null || b == null) return false;
        return a.compareTo(b) == 0;
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
