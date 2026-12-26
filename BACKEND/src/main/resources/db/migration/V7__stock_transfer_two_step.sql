-- Nâng cấp điều chuyển kho lên quy trình 2 bước (In-Transit):
-- Bên A xuất chuyển (status = IN_TRANSIT, trừ kho A, chưa cộng kho B).
-- Bên B xác nhận nhận hàng (status = RECEIVED, cộng đúng số thực nhận vào kho B; thiếu/hỏng tự ghi hao hụt kiểm kê).
-- Dữ liệu cũ đã cộng kho cả 2 bên nên mặc định là RECEIVED với received_quantity = quantity.
ALTER TABLE `stock_transfer`
  ADD COLUMN `status` varchar(20) COLLATE utf8mb4_unicode_ci NOT NULL DEFAULT 'RECEIVED',
  ADD COLUMN `received_quantity` int DEFAULT NULL,
  ADD COLUMN `received_by` bigint DEFAULT NULL,
  ADD COLUMN `received_at` datetime(6) DEFAULT NULL,
  ADD COLUMN `loss_reason` varchar(20) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  ADD COLUMN `receive_note` varchar(255) COLLATE utf8mb4_unicode_ci DEFAULT NULL,
  ADD COLUMN `stock_count_id` bigint DEFAULT NULL;

UPDATE `stock_transfer`
SET `received_quantity` = `quantity`,
    `received_at` = COALESCE(`received_at`, `created_at`)
WHERE `received_quantity` IS NULL;

CREATE INDEX `idx_stock_transfer_status` ON `stock_transfer` (`status`);
CREATE INDEX `idx_stock_transfer_from_branch` ON `stock_transfer` (`from_branch_id`);
CREATE INDEX `idx_stock_transfer_to_branch` ON `stock_transfer` (`to_branch_id`);
