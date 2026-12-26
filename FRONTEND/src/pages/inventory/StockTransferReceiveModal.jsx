import { useState } from 'react';
import { Modal, Button, Input } from '../../components/common';
import { toast } from '../../components/common/toastStore';

/**
 * Hộp thoại để Chi nhánh nhận (B) xác nhận số lượng thực nhận từ phiếu điều chuyển đang vận chuyển.
 * - Nhận đủ: cộng toàn bộ vào tồn kho B.
 * - Nhận thiếu / hỏng giữa đường: bắt buộc chọn lý do, phần thiếu tự động ghi vào Báo cáo hao hụt kiểm kê.
 */
export default function StockTransferReceiveModal({ isOpen, onClose, transfer, onConfirm }) {
  const sentQty = Number(transfer?.quantity) || 0;
  const [receivedQty, setReceivedQty] = useState(() => sentQty);
  const [lossReason, setLossReason] = useState('LOST');
  const [note, setNote] = useState('');
  const [saving, setSaving] = useState(false);

  const [prevId, setPrevId] = useState(transfer?.id);
  if (transfer?.id !== prevId) {
    setPrevId(transfer?.id);
    setReceivedQty(Number(transfer?.quantity) || 0);
    setLossReason('LOST');
    setNote('');
  }

  if (!transfer) return null;

  const numericQty = receivedQty === '' ? 0 : Math.min(sentQty, Math.max(0, Math.floor(Number(receivedQty) || 0)));
  const shortage = sentQty - numericQty;

  const handleSubmit = async (e) => {
    e.preventDefault();
    if (shortage > 0 && !lossReason) {
      toast.warning('Vui lòng chọn lý do chênh lệch / thiếu hàng!');
      return;
    }
    setSaving(true);
    try {
      const ok = await onConfirm(transfer.id, {
        receivedQuantity: numericQty,
        lossReason: shortage > 0 ? lossReason : null,
        note: note.trim(),
      });
      if (ok !== false) onClose();
    } finally {
      setSaving(false);
    }
  };

  return (
    <Modal
      isOpen={isOpen}
      onClose={onClose}
      title={`Xác nhận nhận điều chuyển #${transfer.id}`}
      maxWidth="520px"
      footer={
        <>
          <Button variant="secondary" onClick={onClose}>Hủy</Button>
          <Button variant={shortage > 0 ? 'primary' : 'success'} onClick={handleSubmit} disabled={saving}>
            {saving
              ? 'Đang xác nhận...'
              : shortage > 0
                ? `Xác nhận nhận ${numericQty}/${sentQty} (ghi thiếu ${shortage})`
                : `Xác nhận nhận đủ ${sentQty}`}
          </Button>
        </>
      }
    >
      <form onSubmit={handleSubmit} style={{ display: 'flex', flexDirection: 'column', gap: '12px', fontSize: '13px' }}>
        <div
          style={{
            padding: '10px 12px',
            backgroundColor: 'var(--brand-50)',
            borderRadius: 'var(--radius-sm)',
            display: 'flex',
            flexDirection: 'column',
            gap: '4px',
          }}
        >
          <div><strong>{transfer.productName || `SP #${transfer.productId}`}</strong>{transfer.barcode ? ` (${transfer.barcode})` : ''}</div>
          <div>
            Từ <strong>{transfer.fromBranchName || `Chi nhánh ${transfer.fromBranchId}`}</strong>
            {' → '}
            <strong>{transfer.toBranchName || `Chi nhánh ${transfer.toBranchId}`}</strong>
          </div>
          <div>Số lượng đã xuất chuyển: <strong className="tabular-nums">{sentQty}</strong></div>
          {transfer.note && <div className="text-muted">Ghi chú xuất: {transfer.note}</div>}
        </div>

        <Input
          label={`Số lượng thực nhận (0 – ${sentQty})`}
          type="number"
          min={0}
          max={sentQty}
          value={receivedQty}
          onFocus={(e) => e.target.select()}
          onChange={(e) => {
            const raw = e.target.value;
            setReceivedQty(raw === '' ? '' : Math.min(sentQty, Math.max(0, Math.floor(Number(raw) || 0))));
          }}
          onBlur={() => setReceivedQty(numericQty)}
        />

        {shortage > 0 && (
          <div
            style={{
              padding: '10px 12px',
              borderRadius: 'var(--radius-sm)',
              border: '1px solid var(--danger-border)',
              backgroundColor: 'var(--danger-50)',
              display: 'flex',
              flexDirection: 'column',
              gap: '8px',
            }}
          >
            <div style={{ color: 'var(--danger-700)', fontWeight: 600 }}>
              Thiếu {shortage} sản phẩm so với phiếu xuất. Phần chênh lệch sẽ tự động ghi nhận vào Báo cáo hao hụt (Kiểm kê).
            </div>
            <div>
              <label htmlFor="transfer-loss-reason" className="input-label" style={{ display: 'block', marginBottom: 4 }}>
                Lý do thiếu / hỏng *
              </label>
              <select
                id="transfer-loss-reason"
                className="inv-select"
                style={{ width: '100%' }}
                value={lossReason}
                onChange={(e) => setLossReason(e.target.value)}
              >
                <option value="LOST">Thất lạc / giao thiếu</option>
                <option value="DAMAGED">Hư hỏng / bể vỡ khi vận chuyển</option>
                <option value="EXPIRED">Hết hạn sử dụng</option>
                <option value="OTHER">Khác</option>
              </select>
            </div>
          </div>
        )}

        <Input
          label="Ghi chú khi nhận (tùy chọn)"
          value={note}
          onChange={(e) => setNote(e.target.value)}
          placeholder="vd: Đã kiểm đủ kiện, hoặc móp 2 hộp khi giao..."
        />
      </form>
    </Modal>
  );
}
