import { useRef, useState } from 'react';
import { Modal, Button, Input } from '../../components/common';
import { newRequestId } from '../../utils/requestId';
import { toast } from '../../components/common/toastStore';

export default function StockTransferModal({
  isOpen,
  onClose,
  products = [],
  branches = [],
  currentBranchId = 1,
  currentBranchName,
  onTransfer
}) {
  // Luôn xuất từ chi nhánh đang đăng nhập, chỉ chọn chi nhánh nhận
  const fromBranchId = Number(currentBranchId);
  const targets = branches.filter((b) => Number(b.id) !== fromBranchId);
  const [pickedToBranchId, setToBranchId] = useState('');
  // Danh sách chi nhánh có thể tải xong sau khi mở trang: mặc định chi nhánh nhận đầu tiên
  const toBranchId = pickedToBranchId || targets[0]?.id || '';
  const [productId, setProductId] = useState(products[0]?.id || 1);
  const [quantity, setQuantity] = useState(1);
  const [note, setNote] = useState('');
  // Giữ nguyên mã khi bấm lại sau lỗi mạng; chỉ đổi mã sau khi điều chuyển thành công
  const [requestId, setRequestId] = useState(newRequestId);
  const [saving, setSaving] = useState(false);
  const savingRef = useRef(false);

  const selectedProduct = products.find((p) => p.id === Number(productId));

  const handleSubmit = async (e) => {
    e.preventDefault();
    // Chặn bấm 2 lần liên tiếp trước khi React kịp vẽ lại nút
    if (savingRef.current) return;
    if (!toBranchId || fromBranchId === Number(toBranchId)) {
      toast.warning('Chọn chi nhánh nhận khác chi nhánh đang đăng nhập!');
      return;
    }
    if (!selectedProduct) return;
    if (quantity > selectedProduct.stock) {
      toast.warning(`Tồn kho tại chi nhánh xuất chỉ còn ${selectedProduct.stock} ${selectedProduct.unit}!`);
      return;
    }

    savingRef.current = true;
    setSaving(true);
    try {
      const ok = await onTransfer({
        fromBranchId: Number(fromBranchId),
        toBranchId: Number(toBranchId),
        productId: Number(productId),
        quantity: Number(quantity),
        note,
        requestId
      });
      // Lỗi thì giữ form mở để bấm lại với cùng mã
      if (ok !== false) {
        setRequestId(newRequestId());
        onClose();
      }
    } finally {
      savingRef.current = false;
      setSaving(false);
    }
  };

  return (
    <Modal
      isOpen={isOpen}
      onClose={onClose}
      title="Điều Chuyển Hàng Hóa Giữa Các Chi Nhánh"
      maxWidth="560px"
      footer={
        <>
          <Button variant="secondary" onClick={onClose}>
            Hủy (Esc)
          </Button>
          <Button variant="primary" onClick={handleSubmit} disabled={saving}>
            {saving ? 'Đang xuất chuyển...' : 'Xuất điều chuyển'}
          </Button>
        </>
      }
    >
      <form onSubmit={handleSubmit} style={{ display: 'flex', flexDirection: 'column', gap: '14px' }}>
        <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: '12px' }}>
          <div>
            <label className="input-label" style={{ marginBottom: '4px', display: 'block' }}>
              Từ Chi Nhánh (Xuất)
            </label>
            <div
              style={{
                width: '100%',
                height: '36px',
                display: 'flex',
                alignItems: 'center',
                border: '1px solid var(--border-subtle)',
                borderRadius: 'var(--radius-sm)',
                padding: '0 8px',
                backgroundColor: 'var(--bg-subtle)',
                fontWeight: 600
              }}
            >
              {currentBranchName || `Chi nhánh ${fromBranchId}`}
            </div>
          </div>

          <div>
            <label className="input-label" style={{ marginBottom: '4px', display: 'block' }}>
              Đến Chi Nhánh (Nhận)
            </label>
            <select
              value={toBranchId}
              onChange={(e) => setToBranchId(Number(e.target.value))}
              style={{
                width: '100%',
                height: '36px',
                border: '1px solid var(--border-subtle)',
                borderRadius: 'var(--radius-sm)',
                padding: '0 8px'
              }}
            >
              {targets.map((b) => (
                <option key={b.id} value={b.id}>{b.name}</option>
              ))}
            </select>
          </div>
        </div>

        <div>
          <label className="input-label" style={{ marginBottom: '4px', display: 'block' }}>
            Sản phẩm cần điều chuyển
          </label>
          <select
            value={productId}
            onChange={(e) => setProductId(Number(e.target.value))}
            style={{
              width: '100%',
              height: '36px',
              border: '1px solid var(--border-subtle)',
              borderRadius: 'var(--radius-sm)',
              padding: '0 8px'
            }}
          >
            {products.map((p) => (
              <option key={p.id} value={p.id}>
                {p.name} ({p.unit}) - Tồn hiện tại: {p.stock}
              </option>
            ))}
          </select>
        </div>

        <div>
          <Input
            label={`Số lượng chuyển (Tối đa: ${selectedProduct?.stock || 0} ${selectedProduct?.unit || ''})`}
            type="number"
            min="1"
            max={selectedProduct?.stock || 1}
            value={quantity}
            onChange={(e) => setQuantity(Math.max(1, Number(e.target.value) || 1))}
            required
          />
        </div>

        <div>
          <Input
            label="Ghi chú điều chuyển"
            value={note}
            onChange={(e) => setNote(e.target.value)}
            placeholder="Ví dụ: Bổ sung hàng thiếu hụt cuối tuần..."
          />
        </div>
        <div className="text-muted" style={{ fontSize: '12px', lineHeight: 1.4 }}>
          Quy trình 2 bước: xuất chuyển sẽ trừ ngay tồn kho chi nhánh xuất và chuyển phiếu sang trạng thái
          <strong> Đang vận chuyển</strong>. Tồn kho chi nhánh nhận chỉ được cộng khi quản lý bên nhận bấm xác nhận nhận hàng.
        </div>
      </form>
    </Modal>
  );
}
