import { useMemo, useRef, useState } from 'react';
import { Modal, Button } from '../../components/common';
import { formatCurrency } from '../../utils/formatters';
import { newRequestId } from '../../utils/requestId';
import { toast } from '../../components/common/toastStore';
import { requiresExpiry, suggestedExpiryDate } from '../../utils/categoryExpiry';

const catKey = (c) => (c || '').trim().toLowerCase();

export default function StockInModal({
  isOpen,
  onClose,
  products = [],
  suppliers = [],
  branchId,
  branchName,
  onSaveStockIn,
  initialItems,
  // Lịch sử phiếu nhập (mới nhất trước) để ưu tiên NCC đã nhập mặt hàng gần nhất khi tự chọn NCC
  history = [],
  onOpenPartners
}) {
  // Quy tắc giống đơn đặt hàng và máy chủ (SupplierCategoryRule): NCC chỉ nhập được mặt hàng thuộc danh mục NCC bán.
  // NCC chưa gán danh mục thì không chọn được; mặt hàng chưa có danh mục thì không kiểm tra.
  const categoryOf = useMemo(() => new Map(products.map((p) => [p.id, p.category || null])), [products]);
  const supplierCats = useMemo(
    () => new Map(suppliers.map((s) => [s.id, new Set((s.categories || []).map(catKey))])),
    [suppliers]
  );
  const anySupplierHasCategories = suppliers.some((s) => (s.categories || []).length > 0);

  /** NCC phù hợp nhất cho các dòng: bán đủ danh mục, ưu tiên NCC nhập gần nhất một trong các mặt hàng */
  const pickSupplier = (rows) => {
    const keys = [...new Set(rows.map((it) => catKey(categoryOf.get(Number(it.productId)))).filter(Boolean))];
    const fit = suppliers.filter((s) => {
      const cats = supplierCats.get(s.id);
      return cats && cats.size > 0 && keys.every((k) => cats.has(k));
    });
    if (fit.length === 0) return '';
    const ids = new Set(rows.map((it) => Number(it.productId)));
    for (const slip of history) {
      if (slip.supplierId && fit.some((s) => s.id === Number(slip.supplierId))
          && (slip.items || []).some((it) => ids.has(Number(it.productId)))) {
        return String(slip.supplierId);
      }
    }
    return String(fit[0].id);
  };

  // Mở từ một sản phẩm / từ Dự báo: tự chọn NCC bán đúng danh mục. Form trống thì để người dùng chọn.
  const [supplierId, setSupplierId] = useState(() => (initialItems?.length ? pickSupplier(initialItems) : ''));
  const [note, setNote] = useState('');
  // Một mã cho mỗi lần mở form: bấm lại sau khi lỗi mạng vẫn dùng mã này nên không bị nhập trùng
  const [requestId] = useState(newRequestId);
  const [saving, setSaving] = useState(false);
  const savingRef = useRef(false);
  
  // Stock-in line items (điền sẵn khi mở từ đề xuất nhập hàng của trang Dự báo)
  const [items, setItems] = useState(() => initialItems?.length ? initialItems : [
    {
      productId: products[0]?.id || 1,
      productName: products[0]?.name || '',
      barcode: products[0]?.barcode || '',
      unit: products[0]?.unit || 'Cái',
      quantity: 10,
      unitCost: products[0]?.costPrice || 20000
    }
  ]);

  const selectedCats = supplierId ? supplierCats.get(Number(supplierId)) : null;
  const soldBySupplier = (p) => !selectedCats || !p.category || selectedCats.has(catKey(p.category));
  // Đã chọn NCC thì ô sản phẩm chỉ liệt kê hàng NCC đó bán (giữ lại hàng đang chọn để thấy dòng sai)
  const productOptions = useMemo(
    () => (selectedCats ? products.filter(soldBySupplier) : products),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [products, selectedCats]
  );

  const handleAddItemRow = () => {
    const defaultProduct = productOptions.find((p) => !items.some((it) => it.productId === p.id)) || productOptions[0];
    if (!defaultProduct) return;
    setItems([
      ...items,
      {
        productId: defaultProduct.id,
        productName: defaultProduct.name,
        barcode: defaultProduct.barcode,
        unit: defaultProduct.unit,
        quantity: 10,
        unitCost: defaultProduct.costPrice
      }
    ]);
  };

  const handleProductChange = (index, prodId) => {
    const found = products.find((p) => p.id === Number(prodId));
    if (!found) return;
    const updated = [...items];
    updated[index] = {
      ...updated[index],
      productId: found.id,
      productName: found.name,
      barcode: found.barcode,
      unit: found.unit,
      unitCost: found.costPrice
    };
    setItems(updated);
    if (!supplierId) setSupplierId(pickSupplier(updated));
  };

  const handleQuantityChange = (index, qty) => {
    const updated = [...items];
    updated[index].quantity = Math.max(1, Number(qty) || 1);
    setItems(updated);
  };

  const handleUnitCostChange = (index, cost) => {
    const updated = [...items];
    updated[index].unitCost = Math.max(0, Number(cost) || 0);
    setItems(updated);
  };

  const handleLotChange = (index, field, value) => {
    const updated = [...items];
    updated[index] = { ...updated[index], [field]: value };
    setItems(updated);
  };

  const today = (() => {
    const d = new Date();
    return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
  })();

  const itemNeedsExpiry = (item) => requiresExpiry(categoryOf.get(Number(item.productId)));
  const itemMissingExpiry = (item) => itemNeedsExpiry(item) && !item.expiryDate;
  const missingExpiryCount = items.filter(itemMissingExpiry).length;

  const fillSuggestedExpiries = () => {
    setItems((prev) =>
      prev.map((it) => {
        if (!itemMissingExpiry(it)) return it;
        const cat = categoryOf.get(Number(it.productId));
        return { ...it, expiryDate: suggestedExpiryDate(cat) };
      })
    );
  };

  const handleRemoveRow = (index) => {
    if (items.length <= 1) {
      toast.warning('Phiếu nhập phải có ít nhất 1 sản phẩm!');
      return;
    }
    setItems(items.filter((_, idx) => idx !== index));
  };

  /** Danh mục của dòng mà NCC đang chọn không bán (null nếu hợp lệ) */
  const rowMismatch = (item) => {
    if (!selectedCats) return null;
    const c = categoryOf.get(Number(item.productId));
    return c && !selectedCats.has(catKey(c)) ? c : null;
  };
  const mismatchCount = items.filter(rowMismatch).length;
  const selectedSupplier = suppliers.find((s) => s.id === Number(supplierId));

  // Danh sách NCC: bán đủ danh mục trong phiếu lên đầu; NCC thiếu danh mục / chưa gán danh mục vẫn hiện nhưng khóa
  const itemCatKeys = [...new Set(items.map((it) => catKey(categoryOf.get(Number(it.productId)))).filter(Boolean))];
  const supplierRows = suppliers.map((s) => {
    const cats = supplierCats.get(s.id) || new Set();
    const matched = itemCatKeys.filter((k) => cats.has(k)).length;
    const ok = cats.size > 0 && matched === itemCatKeys.length;
    let label = s.name;
    if (cats.size === 0) label += ' (chưa gán danh mục)';
    else if (itemCatKeys.length > 0 && !ok) label += ` (bán ${matched}/${itemCatKeys.length} danh mục trong phiếu)`;
    return { s, ok, matched, label };
  }).sort((a, b) => (b.ok - a.ok) || (b.matched - a.matched));
  const noSupplierFits = itemCatKeys.length > 0 && !supplierRows.some((r) => r.ok);

  const totalCost = items.reduce(
    (sum, item) => sum + item.quantity * item.unitCost,
    0
  );

  const handleSubmit = async (e) => {
    e.preventDefault();
    // Chặn bấm 2 lần liên tiếp trước khi React kịp vẽ lại nút
    if (savingRef.current) return;
    if (items.length === 0) {
      toast.warning('Vui lòng thêm sản phẩm nhập kho!');
      return;
    }
    if (!supplierId) {
      toast.warning('Vui lòng chọn nhà cung cấp');
      return;
    }
    if (mismatchCount > 0) {
      toast.error(`${selectedSupplier?.name || 'NCC đang chọn'} không bán ${mismatchCount} mặt hàng tô đỏ. Đổi NCC hoặc bỏ các dòng đó sang phiếu khác.`);
      return;
    }
    const missingItem = items.find(itemMissingExpiry);
    if (missingItem) {
      const cat = categoryOf.get(Number(missingItem.productId)) || '';
      toast.warning(`"${missingItem.productName}" thuộc danh mục "${cat}" bắt buộc phải nhập Hạn sử dụng!`);
      return;
    }

    const supplier = suppliers.find((s) => s.id === Number(supplierId));

    const newStockIn = {
      id: `NK-${Date.now().toString().slice(-6)}`,
      supplierId: Number(supplierId),
      supplierName: supplier?.name || 'Nhà cung cấp',
      branchId: Number(branchId),
      branchName: branchName || 'Chi nhánh',
      createdDate: new Date().toLocaleString('vi-VN'),
      employeeName: 'Nguyễn Văn A',
      totalItems: items.reduce((sum, item) => sum + item.quantity, 0),
      totalCost,
      items,
      note,
      requestId
    };

    savingRef.current = true;
    setSaving(true);
    try {
      const ok = await onSaveStockIn(newStockIn);
      // Lỗi thì giữ form mở để bấm lại với cùng mã
      if (ok !== false) onClose();
    } finally {
      savingRef.current = false;
      setSaving(false);
    }
  };

  return (
    <Modal
      isOpen={isOpen}
      onClose={onClose}
      title="Tạo Phiếu Nhập Kho Hàng Hóa (Stock-In)"
      maxWidth="960px"
      footer={
        <>
          <Button variant="secondary" onClick={onClose}>
            Hủy (Esc)
          </Button>
          <Button variant="success" onClick={handleSubmit} disabled={saving || mismatchCount > 0}>
            {saving ? 'Đang lưu...' : 'Hoàn tất & Nhập Kho'}
          </Button>
        </>
      }
    >
      <form onSubmit={handleSubmit} style={{ display: 'flex', flexDirection: 'column', gap: '16px' }}>
        {/* Header fields */}
        <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: '14px' }}>
          <div>
            <label className="input-label" style={{ marginBottom: '4px', display: 'block' }}>
              Nhà cung cấp *
            </label>
            <select
              className="input-control selectable"
              value={supplierId}
              onChange={(e) => setSupplierId(e.target.value)}
              style={{
                width: '100%',
                height: '36px',
                border: '1px solid var(--border-subtle)',
                borderRadius: 'var(--radius-sm)',
                padding: '0 8px',
                backgroundColor: 'var(--bg-surface)'
              }}
            >
              <option value="">Chọn nhà cung cấp...</option>
              {supplierRows.map(({ s, ok, label }) => (
                // NCC không bán đủ vẫn chọn được để thấy dòng nào sai, nhưng không lưu được phiếu
                <option key={s.id} value={s.id} disabled={(supplierCats.get(s.id) || new Set()).size === 0}>
                  {ok && itemCatKeys.length > 0 ? `✓ ${label}` : label}
                </option>
              ))}
            </select>
            {selectedSupplier && (selectedSupplier.categories || []).length > 0 && (
              <div className="text-muted" style={{ fontSize: '11px', marginTop: '4px' }}>
                Bán: {(selectedSupplier.categories || []).join(', ')}
              </div>
            )}
          </div>

          <div>
            <label className="input-label" style={{ marginBottom: '4px', display: 'block' }}>
              Chi nhánh nhập kho
            </label>
            <div
              title="Nhập vào chi nhánh đang đăng nhập. Đăng nhập lại để nhập cho chi nhánh khác."
              style={{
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
              {branchName || `Chi nhánh ${branchId}`}
            </div>
          </div>
        </div>

        {(mismatchCount > 0 || noSupplierFits || !anySupplierHasCategories) && (
          <div
            role="alert"
            style={{
              padding: '8px 12px',
              borderRadius: 'var(--radius-sm)',
              border: '1px solid var(--danger-border)',
              backgroundColor: 'var(--danger-50)',
              color: 'var(--danger-700)',
              fontSize: '12px',
              display: 'flex',
              justifyContent: 'space-between',
              alignItems: 'center',
              gap: '8px'
            }}
          >
            <span>
              {!anySupplierHasCategories
                ? 'Chưa nhà cung cấp nào được gán danh mục hàng cung cấp, nên chưa lập được phiếu nhập. Gán danh mục ở trang Đối tác.'
                : noSupplierFits
                  ? 'Không nhà cung cấp nào bán đủ các danh mục trong phiếu. Tách các mặt hàng khác danh mục sang phiếu riêng, hoặc gán thêm danh mục cho NCC ở trang Đối tác.'
                  : `${selectedSupplier?.name} không bán ${mismatchCount} mặt hàng tô đỏ. Đổi NCC (NCC có dấu ✓ bán đủ) hoặc xóa các dòng đó.`}
            </span>
            {onOpenPartners && (!anySupplierHasCategories || noSupplierFits) && (
              <Button size="sm" variant="secondary" onClick={onOpenPartners}>Mở trang Đối tác</Button>
            )}
          </div>
        )}

        {/* Table of items to stock-in */}
        <div>
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: '8px' }}>
            <span className="font-semibold" style={{ fontSize: '13px' }}>
              Danh sách hàng hóa nhập kho ({items.length} món)
            </span>
            <div style={{ display: 'flex', gap: '8px' }}>
              {missingExpiryCount > 0 && (
                <Button
                  size="sm"
                  variant="ghost"
                  onClick={fillSuggestedExpiries}
                  title="Tự động điền hạn sử dụng gợi ý theo từng danh mục cho các mặt hàng chưa nhập hạn"
                >
                  Điền HSD gợi ý ({missingExpiryCount})
                </Button>
              )}
              <Button size="sm" variant="secondary" onClick={handleAddItemRow}>
                + Thêm mặt hàng
              </Button>
            </div>
          </div>

          <div style={{ border: '1px solid var(--border-subtle)', borderRadius: 'var(--radius-sm)', overflow: 'hidden' }}>
            <table className="data-table" style={{ width: '100%' }}>
              <thead>
                <tr>
                  <th style={{ width: '40px' }}>STT</th>
                  <th>Sản phẩm / Mã vạch</th>
                  <th style={{ width: '100px', textAlign: 'center' }}>Số lượng</th>
                  <th style={{ width: '215px' }} title="Hàng thực phẩm, đồ uống, sữa, bánh kẹo, hóa mỹ phẩm bắt buộc nhập hạn sử dụng">Số lô / Hạn dùng *</th>
                  <th style={{ width: '130px', textAlign: 'right' }}>Giá vốn nhập (₫)</th>
                  <th style={{ width: '130px', textAlign: 'right' }}>Thành tiền</th>
                  <th style={{ width: '50px' }}></th>
                </tr>
              </thead>
              <tbody>
                {items.map((item, idx) => {
                  const bad = rowMismatch(item);
                  return (
                  <tr key={idx} style={bad ? { backgroundColor: 'var(--danger-50)' } : undefined}>
                    <td style={{ textAlign: 'center' }}>{idx + 1}</td>
                    <td>
                      <select
                        value={item.productId}
                        onChange={(e) => handleProductChange(idx, e.target.value)}
                        style={{
                          width: '100%',
                          height: '30px',
                          border: '1px solid var(--border-subtle)',
                          borderRadius: 'var(--radius-xs)',
                          padding: '0 6px',
                          fontSize: '12px'
                        }}
                      >
                        {(productOptions.some((p) => p.id === item.productId)
                          ? productOptions
                          : [...products.filter((p) => p.id === item.productId), ...productOptions]
                        ).map((p) => (
                          <option key={p.id} value={p.id}>
                            {p.name} ({p.unit}) - Tồn: {p.stock}
                          </option>
                        ))}
                      </select>
                      {bad && (
                        <div style={{ color: 'var(--danger-600)', fontSize: '11px', marginTop: '2px' }}>
                          {selectedSupplier?.name} không bán danh mục “{bad}”
                        </div>
                      )}
                    </td>
                    <td style={{ textAlign: 'center' }}>
                      <input
                        type="number"
                        min="1"
                        value={item.quantity}
                        onChange={(e) => handleQuantityChange(idx, e.target.value)}
                        style={{
                          width: '70px',
                          height: '30px',
                          textAlign: 'center',
                          border: '1px solid var(--border-subtle)',
                          borderRadius: 'var(--radius-xs)',
                          fontSize: '13px',
                          fontFamily: 'var(--font-mono)'
                        }}
                      />
                    </td>
                    <td>
                      {(() => {
                        const needExp = itemNeedsExpiry(item);
                        const missExp = needExp && !item.expiryDate;
                        return (
                          <div>
                            <div style={{ display: 'flex', gap: '4px' }}>
                              <input
                                type="text"
                                placeholder="Số lô"
                                value={item.lotNumber || ''}
                                maxLength={50}
                                onChange={(e) => handleLotChange(idx, 'lotNumber', e.target.value)}
                                aria-label={`Số lô dòng ${idx + 1}`}
                                style={{ width: '70px', height: '30px', border: '1px solid var(--border-subtle)', borderRadius: 'var(--radius-xs)', padding: '0 6px', fontSize: '12px' }}
                              />
                              <input
                                type="date"
                                min={today}
                                value={item.expiryDate || ''}
                                onChange={(e) => handleLotChange(idx, 'expiryDate', e.target.value)}
                                aria-label={`Hạn dùng dòng ${idx + 1}`}
                                title={needExp ? 'Bắt buộc nhập hạn sử dụng cho danh mục này' : 'Danh mục này không bắt buộc hạn sử dụng'}
                                style={{
                                  width: '128px',
                                  height: '30px',
                                  border: `1px solid ${missExp ? 'var(--danger-600)' : 'var(--border-subtle)'}`,
                                  borderRadius: 'var(--radius-xs)',
                                  padding: '0 4px',
                                  fontSize: '12px'
                                }}
                              />
                            </div>
                            <div style={{ fontSize: '11px', marginTop: '2px', color: missExp ? 'var(--danger-600)' : 'var(--text-muted)' }}>
                              {needExp ? (missExp ? 'Bắt buộc nhập HSD *' : 'Đã nhập HSD') : 'Không bắt buộc HSD'}
                            </div>
                          </div>
                        );
                      })()}
                    </td>
                    <td style={{ textAlign: 'right' }}>
                      <input
                        type="number"
                        min="0"
                        step="1000"
                        value={item.unitCost}
                        onChange={(e) => handleUnitCostChange(idx, e.target.value)}
                        style={{
                          width: '110px',
                          height: '30px',
                          textAlign: 'right',
                          border: '1px solid var(--border-subtle)',
                          borderRadius: 'var(--radius-xs)',
                          padding: '0 6px',
                          fontSize: '13px',
                          fontFamily: 'var(--font-mono)'
                        }}
                      />
                    </td>
                    <td style={{ textAlign: 'right' }} className="font-semibold tabular-nums text-success">
                      {formatCurrency(item.quantity * item.unitCost)}
                    </td>
                    <td style={{ textAlign: 'center' }}>
                      <button
                        type="button"
                        className="cart-delete-btn"
                        onClick={() => handleRemoveRow(idx)}
                        title="Xóa dòng"
                      >×</button>
                    </td>
                  </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        </div>

        {/* Total Cost & Note */}
        <div style={{
          display: 'flex',
          justifyContent: 'space-between',
          alignItems: 'center',
          padding: '12px 16px',
          backgroundColor: 'var(--brand-50)',
          borderRadius: 'var(--radius-sm)',
          border: '1px solid var(--border-subtle)'
        }}>
          <div style={{ flex: 1, maxWidth: '400px' }}>
            <input
              type="text"
              placeholder="Ghi chú phiếu nhập (số hóa đơn đỏ, chứng từ...)"
              value={note}
              onChange={(e) => setNote(e.target.value)}
              className="pos-note-input"
              style={{ width: '100%', height: '32px' }}
            />
          </div>
          <div>
            <span className="text-muted" style={{ marginRight: '8px' }}>Tổng giá trị nhập kho:</span>
            <span className="font-bold tabular-nums text-success" style={{ fontSize: '20px' }}>
              {formatCurrency(totalCost)}
            </span>
          </div>
        </div>
      </form>
    </Modal>
  );
}
