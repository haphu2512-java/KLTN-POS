-- =====================================================================
-- DỮ LIỆU MẪU NHẬT KÝ GIÁ (product_price_history)
-- =====================================================================
-- An toàn khi chạy nhiều lần (idempotent): chỉ thêm lịch sử cho sản phẩm
-- chưa có dòng nhật ký giá (hoặc có thể xóa bảng rồi chạy lại nếu muốn).
--
-- Cách chạy trên Windows CMD:
--   docker exec -i pos-mysql mysql -uroot -proot --default-character-set=utf8mb4 pos_inventory < data\demo\demo_nhat_ky_gia.sql
--
-- Hoặc PowerShell:
--   Get-Content -Raw -Encoding UTF8 data\demo\demo_nhat_ky_gia.sql | docker exec -i pos-mysql mysql -uroot -proot --default-character-set=utf8mb4 pos_inventory
-- =====================================================================

SET NAMES utf8mb4;

SET @admin_id   = (SELECT id FROM `users` WHERE username = 'admin' LIMIT 1);
SET @admin_name = COALESCE((SELECT full_name FROM `users` WHERE username = 'admin' LIMIT 1), 'Quản Trị Viên');
SET @mgr_id     = (SELECT id FROM `users` WHERE username = 'quanly' LIMIT 1);
SET @mgr_name   = COALESCE((SELECT full_name FROM `users` WHERE username = 'quanly' LIMIT 1), 'Trần Thị Mai');

-- Chọn 15 sản phẩm bán chạy nhất (nếu chưa có hóa đơn thì lấy 15 sản phẩm đầu tiên)
DROP TEMPORARY TABLE IF EXISTS tmp_ph_featured;
CREATE TEMPORARY TABLE tmp_ph_featured (
  rn INT NOT NULL,
  product_id BIGINT NOT NULL,
  cost_price DECIMAL(14,2) NOT NULL,
  sale_price DECIMAL(14,2) NOT NULL,
  PRIMARY KEY (product_id)
);

SET @rn := 0;
INSERT INTO tmp_ph_featured (rn, product_id, cost_price, sale_price)
SELECT (@rn := @rn + 1), t.id, t.cost_price, t.sale_price
FROM (
  SELECT p.id,
         COALESCE(p.cost_price, GREATEST(1000, ROUND(p.sale_price * 0.78, -3))) AS cost_price,
         p.sale_price
  FROM `product` p
  LEFT JOIN (
    SELECT product_id, SUM(quantity) AS total_qty
    FROM `invoice_detail`
    GROUP BY product_id
  ) d ON d.product_id = p.id
  WHERE NOT EXISTS (
    SELECT 1 FROM `product_price_history` h WHERE h.product_id = p.id
  )
  ORDER BY COALESCE(d.total_qty, 0) DESC, p.id ASC
  LIMIT 15
) t;

-- Mốc 1 (INIT): cách đây 90 ngày -> đóng lại khi nhập kho tăng giá vốn
INSERT INTO `product_price_history`
  (`product_id`, `cost_price`, `sale_price`, `effective_from`, `effective_to`, `source`, `changed_by`, `changed_by_name`, `note`)
SELECT
  f.product_id,
  GREATEST(1000, f.cost_price - 2000),
  GREATEST(2000, f.sale_price - 2000),
  DATE_SUB(TIMESTAMP(CURDATE(), '08:00:00'), INTERVAL 90 DAY),
  DATE_SUB(TIMESTAMP(CURDATE(), '09:15:00'), INTERVAL (58 + f.rn) DAY),
  'INIT',
  @admin_id,
  @admin_name,
  'Giá ban đầu khi khởi tạo danh mục'
FROM tmp_ph_featured f;

-- Mốc 2 (STOCK_IN): nhà cung cấp tăng giá vốn +1.000đ, giá bán tạm giữ nguyên
INSERT INTO `product_price_history`
  (`product_id`, `cost_price`, `sale_price`, `effective_from`, `effective_to`, `source`, `changed_by`, `changed_by_name`, `note`)
SELECT
  f.product_id,
  GREATEST(1000, f.cost_price - 1000),
  GREATEST(2000, f.sale_price - 2000),
  DATE_SUB(TIMESTAMP(CURDATE(), '09:15:00'), INTERVAL (58 + f.rn) DAY),
  DATE_SUB(TIMESTAMP(CURDATE(), '10:30:00'), INTERVAL (28 + f.rn) DAY),
  'STOCK_IN',
  @mgr_id,
  @mgr_name,
  CONCAT('Cập nhật giá vốn từ phiếu nhập #', 900 + f.rn)
FROM tmp_ph_featured f;

-- Mốc 3 (PRODUCT_UPDATE): điều chỉnh giá bán +1.000đ theo giá vốn mới
INSERT INTO `product_price_history`
  (`product_id`, `cost_price`, `sale_price`, `effective_from`, `effective_to`, `source`, `changed_by`, `changed_by_name`, `note`)
SELECT
  f.product_id,
  GREATEST(1000, f.cost_price - 1000),
  GREATEST(2000, f.sale_price - 1000),
  DATE_SUB(TIMESTAMP(CURDATE(), '10:30:00'), INTERVAL (28 + f.rn) DAY),
  DATE_SUB(TIMESTAMP(CURDATE(), IF(f.rn % 2 = 0, '14:20:00', '08:45:00')), INTERVAL (f.rn) DAY),
  'PRODUCT_UPDATE',
  @mgr_id,
  @mgr_name,
  'Điều chỉnh giá bán theo mặt bằng thị trường'
FROM tmp_ph_featured f;

-- Mốc 4 (Đang áp dụng, effective_to = NULL): khớp đúng cost_price và sale_price hiện tại của sản phẩm
INSERT INTO `product_price_history`
  (`product_id`, `cost_price`, `sale_price`, `effective_from`, `effective_to`, `source`, `changed_by`, `changed_by_name`, `note`)
SELECT
  f.product_id,
  f.cost_price,
  f.sale_price,
  DATE_SUB(TIMESTAMP(CURDATE(), IF(f.rn % 2 = 0, '14:20:00', '08:45:00')), INTERVAL (f.rn) DAY),
  NULL,
  IF(f.rn % 2 = 0, 'PRODUCT_UPDATE', 'STOCK_IN'),
  IF(f.rn % 2 = 0, @admin_id, @mgr_id),
  IF(f.rn % 2 = 0, @admin_name, @mgr_name),
  IF(f.rn % 2 = 0,
     'Cập nhật giá bán niêm yết hiện hành',
     CONCAT('Cập nhật giá vốn từ phiếu nhập #', 1070 + f.rn))
FROM tmp_ph_featured f;

-- Khởi tạo mốc giá ban đầu cho toàn bộ sản phẩm còn lại
INSERT INTO `product_price_history`
  (`product_id`, `cost_price`, `sale_price`, `effective_from`, `effective_to`, `source`, `changed_by`, `changed_by_name`, `note`)
SELECT
  p.id,
  p.cost_price,
  p.sale_price,
  DATE_SUB(TIMESTAMP(CURDATE(), '08:00:00'), INTERVAL 90 DAY),
  NULL,
  'INIT',
  @admin_id,
  @admin_name,
  'Giá ban đầu'
FROM `product` p
WHERE NOT EXISTS (
  SELECT 1 FROM `product_price_history` h WHERE h.product_id = p.id
);

DROP TEMPORARY TABLE IF EXISTS tmp_ph_featured;

-- Thống kê kết quả
SELECT `source` AS nguon,
       SUM(CASE WHEN effective_to IS NULL THEN 1 ELSE 0 END) AS dang_ap_dung,
       SUM(CASE WHEN effective_to IS NOT NULL THEN 1 ELSE 0 END) AS gia_cu,
       COUNT(*) AS tong
FROM `product_price_history`
GROUP BY `source`
ORDER BY `source`;
