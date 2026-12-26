package com.pos.product;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ProductPriceHistoryRepository extends JpaRepository<ProductPriceHistory, Long> {

    Optional<ProductPriceHistory> findFirstByProductIdAndEffectiveToIsNullOrderByEffectiveFromDesc(Long productId);

    List<ProductPriceHistory> findByProductIdOrderByEffectiveFromDescIdDesc(Long productId);

    @Query("SELECT h FROM ProductPriceHistory h "
            + "WHERE (:productId IS NULL OR h.productId = :productId) "
            + "AND (:kw IS NULL OR h.productId IN ("
            + "  SELECT p.id FROM Product p WHERE LOWER(p.name) LIKE LOWER(CONCAT('%', :kw, '%')) "
            + "  OR LOWER(p.barcode) LIKE LOWER(CONCAT('%', :kw, '%'))"
            + ")) "
            + "ORDER BY h.effectiveFrom DESC, h.id DESC")
    List<ProductPriceHistory> search(@Param("productId") Long productId,
                                     @Param("kw") String keyword,
                                     Pageable pageable);
}
