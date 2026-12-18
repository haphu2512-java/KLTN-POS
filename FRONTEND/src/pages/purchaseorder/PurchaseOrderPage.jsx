import { useEffect, useMemo, useRef, useState } from 'react';
import { useLocation } from 'react-router-dom';
import { Button, Badge, Table } from '../../components/common';
import { purchaseOrderService } from '../../services/purchaseOrderService';
import { purchaseService } from '../../services/purchaseService';
import { productService } from '../../services/productService';
import { formatCurrency, formatDateTime } from '../../utils/formatters';
import '../../components/layout/ManagePage.css';
import { confirmDialog } from '../../components/common/toastStore';
import { DATA_EVENTS, emitDataChange } from '../../utils/dataEvents';
import { requiresExpiry, suggestedExpiryDate } from '../../utils/categoryExpiry';
import { useDateRangeFilter } from '../../hooks/useDateRangeFilter';
import DateRangeFilterBar from '../../components/common/DateRangeFilterBar';

const STATUS = {
  DRAFT: { label: 'Nháp', variant: 'brand' },
  SENT: { label: 'Đã gửi NCC', variant: 'warning' },
  PARTIALLY_RECEIVED: { label: 'Nhận một phần', variant: 'warning' },
  RECEIVED: { label: 'Đã nhận đủ', variant: 'success' },
  CANCELLED: { label: 'Đã hủy', variant: 'neutral' },
};

const errMsg = (err, fallback) => err?.response?.data?.message || fallback;
const remainingOf = (l) => Math.max(0, (l.orderedQty || 0) - (l.receivedQty || 0));
const catKey = (c) => (c || '').trim().toLowerCase();
// Ngày hôm nay theo giờ máy (yyyy-mm-dd), dùng để chặn ngày giao dự kiến ở quá khứ
const todayStr = () => {
  const d = new Date();
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
};

const ORDER_STATUS_OPTIONS = Object.entries(STATUS).map(([value, v]) => ({ value, label: v.label }));
// Đơn chưa đóng luôn hiện trong danh sách dù lập ngày nào (đơn đã gửi thường chờ hàng về vài ngày)
const OPEN_ORDER_STATUSES = ['DRAFT', 'SENT', 'PARTIALLY_RECEIVED'];
const matchOrder = (o, kw) => {
  const id = kw.replace(/^#/, '');
  return (id && String(o.id).includes(id))
    || (o.supplierName || '').toLowerCase().includes(kw)
    || (o.note || '').toLowerCase().includes(kw)
    || (o.source === 'FORECAST' && (kw === 'ai' || kw === 'từ ai'));
};

/**
 * Đơn đặt hàng nhà cung cấp: lập nháp từ đề xuất AI (mỗi NCC một đơn) hoặc tạo tay, sửa số lượng / đơn giá,
 * gửi NCC, rồi nhận hàng (đủ hoặc từng phần). Mỗi lần nhận tạo một phiếu nhập kho, tồn kho tăng đúng số nhận.
 */
export default function PurchaseOrderPage() {
  const location = useLocation();
  const openedFromKey = useRef(null);
  const [orders, setOrders] = useState([]);
  const [current, setCurrent] = useState(null);
  const [suppliers, setSuppliers] = useState([]);
  const [products, setProducts] = useState([]);
  const [days, setDays] = useState(7);
  const [addTerm, setAddTerm] = useState('');
  const [receiveQty, setReceiveQty] = useState({});
  // Hạn dùng của lô nhận lần này, theo productId (tùy chọn)
  const [receiveExpiry, setReceiveExpiry] = useState({});
  const [message, setMessage] = useState(null);
  const [busy, setBusy] = useState(false);
  // Mặc định ô NCC chỉ hiện NCC có bán danh mục của mặt hàng trong đơn; bật để chọn NCC bất kỳ
  const [showAllSuppliers, setShowAllSuppliers] = useState(false);
  // Lỗi của ô Ngày giao dự kiến (thiếu hoặc ở quá khứ) khi bấm Gửi nhà cung cấp
  const [expectedError, setExpectedError] = useState(null);
  const expectedRef = useRef(null);

  // Bộ lọc danh sách đơn bên trái: mặc định hôm nay, đơn chưa đóng luôn hiện
  const filter = useDateRangeFilter(orders, { openStatuses: OPEN_ORDER_STATUSES, matchKeyword: matchOrder });

  const loadList = async () => {
    try {
      const list = await purchaseOrderService.list();
      setOrders(list);
      return list;
    } catch (err) {
      setMessage({ error: true, text: errMsg(err, 'Không tải được danh sách đơn đặt hàng') });
      return [];
    }
  };

  const select = (order) => {
    if (order?.id !== current?.id) {
      setShowAllSuppliers(false);
      setExpectedError(null);
      // Danh mục NCC có thể vừa sửa ở trang Đối tác: tải lại để gợi ý đúng
      purchaseService.getSuppliers().then(setSuppliers).catch(() => {});
    }
    setCurrent(order);
    const qty = {};
    (order?.lines || []).forEach((l) => {
      qty[l.productId] = remainingOf(l);
    });
    setReceiveQty(qty);
    setReceiveExpiry({});
  };

  useEffect(() => {
    // Tải dữ liệu lần đầu; mở sẵn đơn vừa lập nếu đến từ trang Dự báo
    const openId = location.state?.openOrderId;
    // eslint-disable-next-line react-hooks/set-state-in-effect
    loadList().then((list) => {
      const found = openId && list.find((o) => o.id === openId);
      if (found) {
        select(found);
        filter.reveal(found);
      }
    });
    if (location.state?.message) {
      setMessage({ text: location.state.message });
    }
    openedFromKey.current = location.key;
    purchaseService.getSuppliers().then(setSuppliers).catch(() => {});
    productService.getProducts().then(setProducts).catch(() => {});
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  // Trang được giữ lại khi chuyển màn hình: lần sau đến từ trang Dự báo thì tải lại và mở đơn vừa lập
  useEffect(() => {
    if (openedFromKey.current === location.key || !location.state?.openOrderId) return;
    openedFromKey.current = location.key;
    const openId = location.state.openOrderId;
    loadList().then((list) => {
      const found = list.find((o) => o.id === openId);
      if (found) {
        select(found);
        filter.reveal(found);
      }
    });
    // eslint-disable-next-line react-hooks/set-state-in-effect
    if (location.state.message) setMessage({ text: location.state.message });
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [location.key]);

  const run = async (fn, okText) => {
    setBusy(true);
    setMessage(null);
    try {
      const res = await fn();
      if (okText) setMessage({ text: typeof okText === 'function' ? okText(res) : okText });
      return res;
    } catch (err) {
      if (err?.response?.data?.code === 'NO_SUGGESTION') {
        // AI không có gì cần nhập: báo thông tin, không phải lỗi
        setMessage({ text: 'Hiện AI chưa đề xuất nhập mặt hàng nào cho chi nhánh này, chưa cần lập đơn. Bạn vẫn có thể tạo đơn trống và thêm hàng thủ công.' });
      } else {
        setMessage({ error: true, text: errMsg(err, 'Thao tác thất bại') });
      }
      return null;
    } finally {
      setBusy(false);
    }
  };

  const refreshWith = async (order) => {
    if (order?.id) select(order);
    await loadList();
  };

  const createFromAi = async () => {
    const created = await run(
      () => purchaseOrderService.fromForecast(days),
      (list) => {
        const noSupplier = list.find((o) => !o.supplierId);
        return `Đã lập ${list.length} đơn nháp từ đề xuất AI (${days} ngày), mỗi NCC một đơn theo danh mục.`
          + (noSupplier ? ` ${noSupplier.lines?.length || 0} mặt hàng chưa có NCC bán đúng danh mục, nằm ở đơn #${noSupplier.id}.` : ' Kiểm tra số lượng rồi gửi đơn.');
      }
    );
    if (created?.length) {
      filter.reset();
      await refreshWith(created[0]);
    }
  };

  const createEmpty = async () => {
    const order = await run(() => purchaseOrderService.create({ lines: [] }), 'Đã tạo đơn trống, thêm mặt hàng bên dưới');
    if (order) {
      filter.reset();
      await refreshWith(order);
    }
  };

  const editable = current?.status === 'DRAFT';
  const receivable = current?.status === 'SENT' || current?.status === 'PARTIALLY_RECEIVED';
  const lines = useMemo(() => current?.lines || [], [current]);

  // Danh mục của từng dòng: lấy trên dòng đơn, đơn cũ chưa lưu thì tra theo sản phẩm
  const productCategory = useMemo(() => new Map(products.map((p) => [p.id, p.category])), [products]);
  const lineCategory = (l) => l.category || productCategory.get(l.productId) || null;
  const orderCategories = useMemo(() => {
    const m = new Map();
    lines.forEach((l) => {
      const c = lineCategory(l);
      if (c) m.set(catKey(c), c);
    });
    return m;
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [lines, productCategory]);
  const supplierCats = (sup) => new Set((sup?.categories || []).map(catKey));
  const anySupplierHasCategories = suppliers.some((sup) => (sup.categories || []).length > 0);
  const currentSupplier = suppliers.find((sup) => sup.id === current?.supplierId);

  /** NCC gợi ý cho đơn: bán ít nhất một danh mục trong đơn, NCC bán đủ lên trước */
  const supplierChoices = useMemo(() => {
    const total = orderCategories.size;
    const rows = suppliers.map((sup) => {
      const cats = supplierCats(sup);
      const matched = [...orderCategories.keys()].filter((k) => cats.has(k)).length;
      return { sup, matched, total };
    });
    if (showAllSuppliers || !anySupplierHasCategories || total === 0) return { rows, filtered: false };
    const fit = rows.filter((r) => r.matched > 0 || r.sup.id === current?.supplierId).sort((a, b) => b.matched - a.matched);
    return { rows: fit, filtered: true };
  }, [suppliers, orderCategories, showAllSuppliers, anySupplierHasCategories, current?.supplierId]);

  const supplierLabel = ({ sup, matched, total }) => {
    if (!anySupplierHasCategories || total === 0) return sup.name;
    if (matched === total) return `${sup.name} (đủ danh mục)`;
    if (matched === 0) return `${sup.name} (không bán danh mục trong đơn)`;
    return `${sup.name} (bán ${matched}/${total} danh mục)`;
  };

  // Danh mục trong đơn mà NCC đang chọn không bán
  const mismatchedCategories = currentSupplier && anySupplierHasCategories
    ? [...orderCategories.entries()].filter(([k]) => !supplierCats(currentSupplier).has(k)).map(([, c]) => c)
    : [];
  const unsoldCategories = anySupplierHasCategories
    ? [...orderCategories.entries()].filter(([k]) => !suppliers.some((sup) => supplierCats(sup).has(k))).map(([, c]) => c)
    : [];

  const saveLines = (nextLines) =>
    run(() =>
      purchaseOrderService.update(current.id, {
        lines: nextLines.map((l) => ({ productId: l.productId, orderedQty: l.orderedQty, unitCost: l.unitCost })),
      })
    ).then((o) => o && refreshWith(o));

  const patchLine = (line, patch) => saveLines(lines.map((l) => (l.productId === line.productId ? { ...l, ...patch } : l)));

  const addProduct = (e) => {
    e.preventDefault();
    const term = addTerm.trim().toLowerCase();
    if (!term) return;
    const p = products.find((x) => x.name.toLowerCase() === term || String(x.barcode || '').toLowerCase() === term);
    if (!p) {
      setMessage({ error: true, text: 'Không tìm thấy sản phẩm theo tên hoặc mã vạch' });
      return;
    }
    setAddTerm('');
    const existing = lines.find((l) => l.productId === p.id);
    if (existing) return patchLine(existing, { orderedQty: existing.orderedQty + 1 });
    return saveLines([...lines, { productId: p.id, orderedQty: 1, unitCost: p.costPrice }]);
  };

  const setSupplier = (supplierId) =>
    run(() => purchaseOrderService.update(current.id, { supplierId: Number(supplierId) })).then((o) => o && refreshWith(o));
  const setExpected = (date) => {
    if (!date) return;
    if (date < todayStr()) {
      setExpectedError('Ngày giao dự kiến không được ở quá khứ');
      return;
    }
    setExpectedError(null);
    return run(() => purchaseOrderService.update(current.id, { expectedDate: date })).then((o) => o && refreshWith(o));
  };

  const removeLine = async (line) => {
    const last = lines.length === 1;
    const ok = await confirmDialog(
      `Xóa "${line.productName}" khỏi đơn #${current.id}?`
        + (last ? ' Đây là mặt hàng cuối cùng, đơn sẽ trống và chưa gửi được cho đến khi thêm hàng.' : ''),
      { title: 'Xóa mặt hàng khỏi đơn', confirmText: 'Xóa', cancelText: 'Không', danger: true }
    );
    if (!ok) return;
    const o = await run(() => purchaseOrderService.removeLine(current.id, line.productId), `Đã xóa ${line.productName} khỏi đơn`);
    if (o) await refreshWith(o);
  };

  const send = async () => {
    // Bắt buộc có ngày giao dự kiến, không ở quá khứ, trước khi gửi NCC
    const err = !current.expectedDate
      ? 'Chọn ngày giao dự kiến trước khi gửi đơn cho nhà cung cấp'
      : current.expectedDate < todayStr()
        ? 'Ngày giao dự kiến đã qua, chọn lại ngày từ hôm nay trở đi'
        : null;
    if (err) {
      setExpectedError(err);
      setMessage({ error: true, text: err });
      expectedRef.current?.focus();
      return;
    }
    setExpectedError(null);
    const o = await run(() => purchaseOrderService.send(current.id), 'Đã chuyển sang Đã gửi nhà cung cấp');
    if (o) await refreshWith(o);
  };

  const lineNeedsExpiry = (l) => requiresExpiry(lineCategory(l));
  const missingReceiveExpiryLines = lines.filter((l) => {
    const qty = Math.min(remainingOf(l), Math.max(0, Math.floor(Number(receiveQty[l.productId]) || 0)));
    return qty > 0 && lineNeedsExpiry(l) && !receiveExpiry[l.productId];
  });

  const fillSuggestedReceiveExpiries = () => {
    setReceiveExpiry((prev) => {
      const next = { ...prev };
      lines.forEach((l) => {
        const qty = Math.min(remainingOf(l), Math.max(0, Math.floor(Number(receiveQty[l.productId]) || 0)));
        if (qty > 0 && lineNeedsExpiry(l) && !next[l.productId]) {
          next[l.productId] = suggestedExpiryDate(lineCategory(l));
        }
      });
      return next;
    });
  };

  const receive = async () => {
    const payload = lines
      .map((l) => ({
        productId: l.productId,
        quantity: Math.min(remainingOf(l), Math.max(0, Math.floor(Number(receiveQty[l.productId]) || 0))),
        unitCost: l.unitCost,
        expiryDate: receiveExpiry[l.productId] || undefined,
      }))
      .filter((l) => l.quantity > 0);
    if (payload.length === 0) {
      setMessage({ error: true, text: 'Nhập số lượng nhận cho ít nhất một mặt hàng' });
      return;
    }
    if (missingReceiveExpiryLines.length > 0) {
      const first = missingReceiveExpiryLines[0];
      setMessage({
        error: true,
        text: `"${first.productName}" (danh mục "${lineCategory(first)}") bắt buộc phải nhập Hạn sử dụng trước khi nhận hàng vào kho`,
      });
      return;
    }
    const res = await run(
      () => purchaseOrderService.receive(current.id, payload),
      (r) => `Đã nhận hàng, tạo phiếu nhập kho #${r?.stockIn?.id ?? ''} và cộng tồn kho`
    );
    if (res) {
      // Trang Kho hàng đang được giữ sống ở nền: báo để tải lại lịch sử phiếu nhập và tồn kho
      emitDataChange(DATA_EVENTS.STOCK_IN_CHANGED, {
        branchId: res.stockIn?.branch?.id ?? res.order?.branchId,
        stockInId: res.stockIn?.id,
      });
    }
    if (res?.order) await refreshWith(res.order);
  };

  // Số nhóm khi tách: mỗi danh mục một nhóm, các dòng chưa có danh mục gộp một nhóm
  const splitGroups = orderCategories.size + (lines.some((l) => !lineCategory(l)) ? 1 : 0);

  const splitByCategory = async () => {
    const names = [...orderCategories.values()];
    const ok = await confirmDialog(
      `Tách đơn #${current.id} thành ${splitGroups} đơn, mỗi đơn một danh mục (${names.join(', ')}). `
        + 'Mỗi đơn tự gán nhà cung cấp có bán danh mục đó; danh mục chưa ai bán thì để trống nhà cung cấp.',
      { title: 'Tách ra các đơn theo danh mục', confirmText: 'Tách đơn', cancelText: 'Không' }
    );
    if (!ok) return;
    const list = await run(
      () => purchaseOrderService.splitByCategory(current.id),
      (res) => {
        const noSupplier = res.filter((o) => !o.supplierId).length;
        return `Đã tách thành ${res.length} đơn theo danh mục`
          + (noSupplier ? `, ${noSupplier} đơn chưa có nhà cung cấp bán danh mục đó.` : ', đơn nào cũng đã có nhà cung cấp.');
      }
    );
    if (list?.length) await refreshWith(list[0]);
  };

  const cancel = async () => {
    if (!(await confirmDialog(`Hủy đơn đặt hàng #${current.id}?`, { title: 'Hủy đơn đặt hàng', confirmText: 'Hủy đơn', cancelText: 'Không', danger: true }))) return;
    const o = await run(() => purchaseOrderService.cancel(current.id), 'Đã hủy đơn');
    if (o) await refreshWith(o);
  };

  const total = lines.reduce((s, l) => s + (l.orderedQty || 0) * (Number(l.unitCost) || 0), 0);

  const lineColumns = [
    {
      key: 'productName',
      title: 'Sản phẩm',
      render: (v, l) => (
        <div>
          <div>{v}</div>
          <div className="mp-muted">
            {l.barcode}
            {lineCategory(l) ? ` · ${lineCategory(l)}` : ''}
            {currentSupplier && mismatchedCategories.some((c) => catKey(c) === catKey(lineCategory(l))) && (
              <span style={{ color: 'var(--danger-600)' }}> · NCC đang chọn không bán danh mục này</span>
            )}
          </div>
          {l.forecastNote && (
            <div className="mp-muted" title="Lý do AI đề xuất">
              AI: {l.forecastNote}
              {l.suggestedQty != null && l.suggestedQty !== l.orderedQty ? ` · đề xuất ${l.suggestedQty}` : ''}
            </div>
          )}
        </div>
      ),
    },
    {
      key: 'orderedQty',
      title: 'Đặt',
      align: 'right',
      width: 100,
      render: (v, l) =>
        editable ? (
          <input
            type="number"
            min={1}
            className="mp-input mp-qty"
            defaultValue={v}
            key={`${l.productId}-q-${v}`}
            aria-label={`Số lượng đặt ${l.productName}`}
            onBlur={(e) => {
              const n = Math.max(0, Math.floor(Number(e.target.value) || 0));
              if (n !== v) {
                if (n === 0) {
                  // Đặt 0 coi như muốn bỏ mặt hàng: hỏi lại, không đồng ý thì trả số cũ
                  e.target.value = v;
                  removeLine(l);
                } else patchLine(l, { orderedQty: n });
              }
            }}
          />
        ) : (
          v
        ),
    },
    {
      key: 'unitCost',
      title: 'Đơn giá',
      align: 'right',
      width: 130,
      render: (v, l) =>
        editable ? (
          <input
            type="number"
            min={0}
            step={100}
            className="mp-input mp-qty"
            style={{ width: 110 }}
            defaultValue={v ?? ''}
            key={`${l.productId}-c-${v}`}
            aria-label={`Đơn giá ${l.productName}`}
            onBlur={(e) => {
              const n = Math.max(0, Number(e.target.value) || 0);
              if (n !== Number(v)) patchLine(l, { unitCost: n });
            }}
          />
        ) : (
          formatCurrency(v || 0)
        ),
    },
    { key: 'amount', title: 'Thành tiền', align: 'right', width: 120, render: (_, l) => formatCurrency((l.orderedQty || 0) * (Number(l.unitCost) || 0)) },
    ...(editable
      ? [{
          key: 'remove',
          title: '',
          align: 'center',
          width: 48,
          render: (_, l) => (
            <Button
              variant="ghost"
              size="sm"
              disabled={busy}
              onClick={() => removeLine(l)}
              title="Xóa mặt hàng khỏi đơn"
              aria-label={`Xóa ${l.productName} khỏi đơn`}
              style={{ color: 'var(--danger-600)' }}
            >
              ×
            </Button>
          ),
        }]
      : []),
    ...(current && current.status !== 'DRAFT'
      ? [{ key: 'receivedQty', title: 'Đã nhận', align: 'right', width: 90, render: (v) => v || 0 }]
      : []),
    ...(receivable
      ? [
          {
            key: 'receiveNow',
            title: 'Nhận lần này',
            align: 'right',
            width: 120,
            render: (_, l) => (
              <input
                type="number"
                min={0}
                max={remainingOf(l)}
                className="mp-input mp-qty"
                value={receiveQty[l.productId] ?? 0}
                disabled={remainingOf(l) === 0}
                aria-label={`Số nhận lần này ${l.productName}`}
                onFocus={(e) => e.target.select()}
                onChange={(e) => {
                  const raw = e.target.value;
                  setReceiveQty((q) => ({
                    ...q,
                    [l.productId]: raw === '' ? '' : Math.max(0, Math.floor(Number(raw) || 0)),
                  }));
                }}
                onBlur={(e) => {
                  const raw = e.target.value;
                  setReceiveQty((q) => ({
                    ...q,
                    [l.productId]: Math.min(remainingOf(l), Math.max(0, Math.floor(Number(raw) || 0))),
                  }));
                }}
              />
            ),
          },
          {
            key: 'expiry',
            title: 'Hạn dùng *',
            width: 155,
            render: (_, l) => {
              const rem = remainingOf(l);
              const qty = Math.min(rem, Math.max(0, Math.floor(Number(receiveQty[l.productId]) || 0)));
              const needExp = lineNeedsExpiry(l);
              const missExp = qty > 0 && needExp && !receiveExpiry[l.productId];
              return (
                <div>
                  <input
                    type="date"
                    className="mp-input"
                    min={todayStr()}
                    value={receiveExpiry[l.productId] || ''}
                    disabled={rem === 0}
                    style={missExp ? { borderColor: 'var(--danger-600)' } : undefined}
                    aria-label={`Hạn dùng lô nhận ${l.productName}`}
                    title={needExp ? 'Bắt buộc nhập hạn sử dụng cho danh mục này' : 'Danh mục này không bắt buộc hạn sử dụng'}
                    onChange={(e) => setReceiveExpiry((x) => ({ ...x, [l.productId]: e.target.value }))}
                  />
                  {rem > 0 && (
                    <div className="mp-muted" style={missExp ? { color: 'var(--danger-600)' } : undefined}>
                      {needExp ? (missExp ? 'Bắt buộc HSD *' : '') : 'Không bắt buộc'}
                    </div>
                  )}
                </div>
              );
            },
          },
        ]
      : []),
  ];

  const listColumns = [
    { key: 'id', title: 'Đơn', width: 60, render: (v) => `#${v}` },
    {
      key: 'supplierName',
      title: 'Nhà cung cấp',
      render: (v, o) => (
        <div>
          <div>{v || <span className="mp-diff-neg">Chưa chọn NCC</span>}</div>
          <div className="mp-muted">
            {formatDateTime(o.createdAt)}
            {o.source === 'FORECAST' ? ' · từ AI' : ''}
          </div>
        </div>
      ),
    },
    { key: 'totalAmount', title: 'Tổng', align: 'right', render: (v) => formatCurrency(v || 0) },
    { key: 'status', title: 'Trạng thái', render: (v) => <Badge variant={STATUS[v]?.variant}>{STATUS[v]?.label || v}</Badge> },
  ];

  return (
    <div className="mp-page">
      <header className="page-header">
        <h1 className="page-title">Đặt hàng nhà cung cấp</h1>
        <span className="page-subtitle">
          Lập đơn từ đề xuất nhập hàng của AI, gửi nhà cung cấp và nhận hàng vào kho
        </span>
      </header>

      <div className="mp-content">
        <div className="mp-toolbar">
          <div className="mp-toolbar-left">
            <label className="mp-muted" htmlFor="po-days">Dự báo cho</label>
            <select id="po-days" className="mp-select" value={days} onChange={(e) => setDays(Number(e.target.value))}>
              <option value={7}>7 ngày</option>
              <option value={14}>14 ngày</option>
              <option value={30}>30 ngày</option>
            </select>
            <Button variant="primary" onClick={createFromAi} disabled={busy}>Lập đơn từ đề xuất AI</Button>
          </div>
          <div className="mp-actions">
            <Button variant="secondary" onClick={createEmpty} disabled={busy}>Tạo đơn trống</Button>
          </div>
        </div>

        {message && (
          <div className={`mp-card mp-card-pad ${message.error ? 'mp-diff-neg' : ''}`} role="status">
            {message.text}
          </div>
        )}

        <div className="mp-split">
          <div className="mp-card">
            <DateRangeFilterBar
              filter={filter}
              statusOptions={ORDER_STATUS_OPTIONS}
              placeholder="Tìm theo #đơn, nhà cung cấp, ghi chú..."
              noun="đơn"
              openLabel="đơn chưa nhận xong"
            />

            <Table
              columns={listColumns}
              data={filter.filtered}
              onRowClick={select}
              selectedKey={current?.id}
              emptyText={orders.length === 0 ? 'Chưa có đơn đặt hàng' : 'Không tìm thấy đơn phù hợp bộ lọc'}
              maxHeight="60vh"
            />
          </div>

          <div className="mp-card">
            {!current ? (
              <div className="mp-empty-state">
                <svg width="40" height="40" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.4" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                  <path d="M3 3h2l2.4 12.2a2 2 0 0 0 2 1.6h8.2a2 2 0 0 0 2-1.6L21 7H6M10 21a1 1 0 1 0 0-2 1 1 0 0 0 0 2zM18 21a1 1 0 1 0 0-2 1 1 0 0 0 0 2z" />
                </svg>
                <strong>Chưa chọn đơn đặt hàng</strong>
                <span>
                  Chọn một đơn bên trái, hoặc bấm “Lập đơn từ đề xuất AI” để hệ thống gom các mặt hàng cần nhập theo
                  nhà cung cấp có bán đúng danh mục.
                </span>
              </div>
            ) : (
              <>
                <div className="mp-toolbar" style={{ border: 'none', borderRadius: 0 }}>
                  <div className="mp-toolbar-left">
                    <strong>Đơn #{current.id}</strong>
                    <Badge variant={STATUS[current.status]?.variant}>{STATUS[current.status]?.label}</Badge>
                    {current.note && <span className="mp-muted">{current.note}</span>}
                  </div>
                  <div className="mp-actions">
                    {editable && (
                      <Button variant="primary" disabled={busy || lines.length === 0 || !current.supplierId} onClick={send}
                        title={!current.supplierId ? 'Chọn nhà cung cấp trước' : undefined}>
                        Gửi nhà cung cấp
                      </Button>
                    )}
                    {editable && splitGroups >= 2 && (
                      <Button variant="secondary" disabled={busy} onClick={splitByCategory}
                        title="Mỗi danh mục một đơn riêng, tự gán nhà cung cấp bán danh mục đó">
                        Tách ra các đơn theo danh mục
                      </Button>
                    )}
                    {receivable && missingReceiveExpiryLines.length > 0 && (
                      <Button
                        variant="secondary"
                        disabled={busy}
                        onClick={fillSuggestedReceiveExpiries}
                        title="Điền hạn sử dụng gợi ý theo từng danh mục cho các mặt hàng đang nhận mà chưa có hạn"
                      >
                        Điền HSD gợi ý ({missingReceiveExpiryLines.length})
                      </Button>
                    )}
                    {receivable && (
                      <Button variant="success" disabled={busy} onClick={receive}>Nhận hàng vào kho</Button>
                    )}
                    {(editable || receivable) && (
                      <Button variant="ghost" disabled={busy} onClick={cancel}>Hủy đơn</Button>
                    )}
                  </div>
                </div>

                <div className="mp-card-pad" style={{ display: 'flex', flexWrap: 'wrap', gap: 12, alignItems: 'center', borderTop: '1px solid var(--border-subtle)' }}>
                  <label className="mp-muted" htmlFor="po-supplier">Nhà cung cấp</label>
                  {editable ? (
                    <>
                      <select id="po-supplier" className="mp-select" value={current.supplierId || ''} onChange={(e) => e.target.value && setSupplier(e.target.value)}>
                        <option value="">
                          {supplierChoices.filtered && supplierChoices.rows.length === 0
                            ? 'Chưa có NCC nào bán danh mục trong đơn'
                            : 'Chọn nhà cung cấp...'}
                        </option>
                        {supplierChoices.rows.map((r) => (
                          <option key={r.sup.id} value={r.sup.id}>{supplierLabel(r)}</option>
                        ))}
                      </select>
                      {anySupplierHasCategories && orderCategories.size > 0 && (
                        <label className="mp-muted" style={{ display: 'inline-flex', alignItems: 'center', gap: 4 }}>
                          <input type="checkbox" checked={showAllSuppliers} onChange={(e) => setShowAllSuppliers(e.target.checked)} />
                          Hiện tất cả NCC
                        </label>
                      )}
                    </>
                  ) : (
                    <strong>{current.supplierName || '—'}</strong>
                  )}
                  <label className="mp-muted" htmlFor="po-expected">
                    Ngày giao dự kiến{editable && <span style={{ color: 'var(--danger-600)' }}> *</span>}
                  </label>
                  {editable ? (
                    <>
                      <input
                        id="po-expected"
                        ref={expectedRef}
                        type="date"
                        className="mp-input"
                        min={todayStr()}
                        value={current.expectedDate || ''}
                        onChange={(e) => setExpected(e.target.value)}
                        aria-invalid={!!expectedError}
                        aria-describedby={expectedError ? 'po-expected-error' : undefined}
                        style={expectedError ? { borderColor: 'var(--danger-600)', boxShadow: '0 0 0 2px rgba(220, 38, 38, 0.15)' } : undefined}
                      />
                      {expectedError && (
                        <span id="po-expected-error" role="alert" style={{ color: 'var(--danger-600)', fontSize: 13 }}>
                          {expectedError}
                        </span>
                      )}
                    </>
                  ) : (
                    <span>{current.expectedDate || '—'}</span>
                  )}
                  {current.sentAt && <span className="mp-muted">Gửi lúc {formatDateTime(current.sentAt)}</span>}
                  {editable && unsoldCategories.length > 0 && (
                    <span className="mp-muted" style={{ flexBasis: '100%' }}>
                      Chưa NCC nào bán danh mục: {unsoldCategories.join(', ')}. Gán danh mục cho NCC ở trang Đối tác.
                    </span>
                  )}
                  {editable && mismatchedCategories.length > 0 && (
                    <span style={{ flexBasis: '100%', color: 'var(--danger-600)', fontSize: 13 }}>
                      {currentSupplier.name} không bán: {mismatchedCategories.join(', ')}. Bỏ các mặt hàng này khỏi đơn hoặc chọn NCC khác.
                    </span>
                  )}
                </div>

                {editable && (
                  <form onSubmit={addProduct} className="mp-card-pad" style={{ display: 'flex', gap: 8, borderTop: '1px solid var(--border-subtle)' }}>
                    <input
                      className="mp-input"
                      style={{ flex: 1 }}
                      list="po-products"
                      placeholder="Thêm mặt hàng: gõ tên hoặc quét mã vạch rồi Enter"
                      value={addTerm}
                      onChange={(e) => setAddTerm(e.target.value)}
                      aria-label="Thêm mặt hàng"
                    />
                    <datalist id="po-products">
                      {products.slice(0, 2000).map((p) => (
                        <option key={p.id} value={p.name}>{p.barcode}</option>
                      ))}
                    </datalist>
                    <Button type="submit" variant="secondary" disabled={busy || !addTerm.trim()}>Thêm</Button>
                  </form>
                )}

                <Table columns={lineColumns} data={lines} rowKey="productId" emptyText="Đơn chưa có mặt hàng nào" maxHeight="55vh" />

                <div className="mp-pager">
                  <span className="mp-muted">{lines.length} mặt hàng</span>
                  <span>
                    Tổng giá trị đơn: <strong>{formatCurrency(total)}</strong>
                  </span>
                </div>
              </>
            )}
          </div>
        </div>
      </div>
    </div>
  );
}
