-- Liên kết hai chiều giữa Phiếu kiểm kê và Phiếu nhập kho điều chỉnh (sinh tự động khi kiểm kê thừa hàng)
-- và lưu hạn sử dụng (tùy chọn) cho dòng hàng dư trên phiếu kiểm kê để đồng bộ theo dõi FEFO.
ALTER TABLE `stock_in` ADD COLUMN `stock_count_id` bigint DEFAULT NULL;
CREATE INDEX `idx_stock_in_stock_count` ON `stock_in` (`stock_count_id`);

ALTER TABLE `stock_count` ADD COLUMN `adjustment_stock_in_id` bigint DEFAULT NULL;
ALTER TABLE `stock_count_line` ADD COLUMN `expiry_date` date DEFAULT NULL;
