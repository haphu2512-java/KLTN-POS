-- Nhật ký giá vốn & giá bán của sản phẩm theo khoảng thời gian hiệu lực (effective_from -> effective_to).
-- effective_to IS NULL nghĩa là mức giá đang áp dụng cho đến hiện tại.
CREATE TABLE IF NOT EXISTS `product_price_history` (
  `id` bigint NOT NULL AUTO_INCREMENT,
  `product_id` bigint NOT NULL,
  `cost_price` decimal(14,2) DEFAULT NULL,
  `sale_price` decimal(14,2) NOT NULL,
  `effective_from` datetime(6) NOT NULL,
  `effective_to` datetime(6) DEFAULT NULL,
  `source` varchar(40) COLLATE utf8mb4_unicode_ci NOT NULL,
  `changed_by` bigint DEFAULT NULL,
  `changed_by_name` varchar(100) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  `note` varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_price_hist_product` (`product_id`),
  KEY `idx_price_hist_effective_from` (`effective_from`),
  KEY `idx_price_hist_open` (`product_id`, `effective_to`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Khởi tạo dòng giá ban đầu cho toàn bộ sản phẩm hiện có
INSERT INTO `product_price_history` (`product_id`, `cost_price`, `sale_price`, `effective_from`, `effective_to`, `source`, `note`)
SELECT p.id, p.cost_price, p.sale_price, COALESCE(p.created_at, NOW(6)), NULL, 'INIT', 'Giá ban đầu'
FROM `product` p
WHERE NOT EXISTS (
  SELECT 1 FROM `product_price_history` h WHERE h.product_id = p.id
);
