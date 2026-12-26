-- Hoàn trả hàng hư hỏng / hết hạn (không bán lại được): không cộng lại tồn kho bán
-- và tự động ghi nhận phiếu kiểm kê xuất hao hụt đã duyệt để đồng bộ báo cáo hao hụt.
ALTER TABLE `invoice_return` ADD COLUMN `restock` tinyint(1) NOT NULL DEFAULT 1;
ALTER TABLE `invoice_return` ADD COLUMN `loss_reason` varchar(20) COLLATE utf8mb4_unicode_ci DEFAULT NULL;
ALTER TABLE `invoice_return` ADD COLUMN `stock_count_id` bigint DEFAULT NULL;
CREATE INDEX `idx_return_stock_count` ON `invoice_return` (`stock_count_id`);
