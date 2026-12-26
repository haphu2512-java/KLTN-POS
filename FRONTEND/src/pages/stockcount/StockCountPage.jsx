import { useEffect, useMemo, useRef, useState } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';
import { Button, Badge, Table } from '../../components/common';
import { stockCountService } from '../../services/stockCountService';
import { productService } from '../../services/productService';
import { formatCurrency, formatDateTime } from '../../utils/formatters';
import '../../components/layout/ManagePage.css';
import { useDateRangeFilter } from '../../hooks/useDateRangeFilter';
import DateRangeFilterBar from '../../components/common/DateRangeFilterBar';
import { confirmDialog } from '../../components/common/toastStore';
import { DATA_EVENTS, emitDataChange } from '../../utils/dataEvents';
import { requiresExpiry } from '../../utils/categoryExpiry';

const STATUS = {
  DRAFT: { label: 'Đang đếm', variant: 'brand' },
  SUBMITTED: { label: 'Chờ duyệt', variant: 'warning' },
  APPROVED: { label: 'Đã duyệt', variant: 'success' },
  CANCELLED: { label: 'Đã hủy', variant: 'neutral' },
};

const errMsg = (err, fallback) => err?.response?.data?.message || fallback;

const COUNT_STATUS_OPTIONS = Object.entries(STATUS).map(([value, v]) => ({ value, label: v.label }));
// Phiếu đang đếm / chờ duyệt luôn hiện dù tạo ngày nào
const OPEN_COUNT_STATUSES = ['DRAFT', 'SUBMITTED'];
const matchCount = (c, kw) => {
  const id = kw.replace(/^#/, '');
  return (id && String(c.id).includes(id))
    || (c.note || '').toLowerCase().includes(kw)
    || (c.createdByName || '').toLowerCase().includes(kw)
    || (c.approvedByName || '').toLowerCase().includes(kw);
};

/**
 * Kiểm kê và điều chỉnh tồn kho: nhân viên kho tạo phiếu, quét mã (máy quét USB gõ mã + Enter) để đếm,
 * chọn lý do cho dòng lệch rồi gửi duyệt; quản lý duyệt thì tồn được cộng/trừ đúng phần chênh lệch.
 */
export default function StockCountPage({ currentUser, branchId, branchName }) {
  const canApprove = currentUser?.role === 'ADMIN' || currentUser?.role === 'MANAGER';
  const [counts, setCounts] = useState([]);
  const [current, setCurrent] = useState(null);
  const [reasons, setReasons] = useState([]);
  const [products, setProducts] = useState([]);
  const [shrinkage, setShrinkage] = useState(null);
  const [scan, setScan] = useState('');
  const [note, setNote] = useState('');
  const [message, setMessage] = useState(null);
  const [busy, setBusy] = useState(false);
  const scanRef = useRef(null);
  const location = useLocation();
  const navigate = useNavigate();
  const openedFromKey = useRef(null);

  // Bộ lọc danh sách phiếu bên trái: mặc định hôm nay, phiếu đang đếm / chờ duyệt luôn hiện
  const filter = useDateRangeFilter(counts, { openStatuses: OPEN_COUNT_STATUSES, matchKeyword: matchCount });

  const loadList = async () => {
    try {
      setCounts(await stockCountService.list(branchId));
    } catch (err) {
      setMessage({ error: true, text: errMsg(err, 'Không tải được danh sách phiếu') });
    }
  };
  const loadShrinkage = () =>
    stockCountService.shrinkage(branchId ? { branchId } : {}).then(setShrinkage).catch(() => setShrinkage(null));

  useEffect(() => {
    // Tải dữ liệu theo chi nhánh đang đăng nhập
    // eslint-disable-next-line react-hooks/set-state-in-effect
    setCurrent(null);
    loadList();
    loadShrinkage();
    // Mở sẵn phiếu vừa lập từ nơi khác (vd. phiếu hủy hàng hết hạn ở trang Kho)
    if (location.state?.openCountId) {
      stockCountService.get(location.state.openCountId).then((sc) => {
        setCurrent(sc);
        filter.reveal(sc);
      }).catch(() => {});
      if (location.state.message) setMessage({ text: location.state.message });
    }
    openedFromKey.current = location.key;
    stockCountService.reasons().then(setReasons).catch(() => {});
    productService.getProducts().then(setProducts).catch(() => {});
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [branchId]);

  // Trang được giữ lại khi chuyển màn hình: lần sau được mở kèm phiếu thì tải lại danh sách và mở phiếu đó
  useEffect(() => {
    if (openedFromKey.current === location.key || !location.state?.openCountId) return;
    openedFromKey.current = location.key;
    loadList();
    stockCountService.get(location.state.openCountId).then((sc) => {
      setCurrent(sc);
      filter.reveal(sc);
    }).catch(() => {});
    // eslint-disable-next-line react-hooks/set-state-in-effect
    if (location.state.message) setMessage({ text: location.state.message });
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [location.key]);

  const editable = current?.status === 'DRAFT';
  const run = async (fn, okText) => {
    setBusy(true);
    setMessage(null);
    try {
      const res = await fn();
      if (res?.id) setCurrent(res);
      if (okText) setMessage({ text: okText });
      return res;
    } catch (err) {
      setMessage({ error: true, text: errMsg(err, 'Thao tác thất bại') });
      return null;
    } finally {
      setBusy(false);
    }
  };

  const createCount = async () => {
    const res = await run(() => stockCountService.create(note.trim()), 'Đã tạo phiếu, quét mã để bắt đầu đếm');
    if (res) {
      setNote('');
      filter.reset();
      loadList();
      setTimeout(() => scanRef.current?.focus(), 50);
    }
  };

  const open = (c) => run(() => stockCountService.get(c.id));

  // Mỗi lần quét (hoặc gõ mã / chọn tên rồi Enter) cộng thêm 1
  const handleScan = async (e) => {
    e.preventDefault();
    const term = scan.trim();
    if (!term || !current) return;
    const byName = products.find((p) => p.name.toLowerCase() === term.toLowerCase());
    const line = byName ? { productId: byName.id, add: true, countedQty: 1 } : { barcode: term, add: true, countedQty: 1 };
    const res = await run(() => stockCountService.upsertLine(current.id, line));
    if (res && (current.lines || []).length !== (res.lines || []).length) loadList();
    setScan('');
    scanRef.current?.focus();
  };

  const setLine = (l, patch) =>
    run(() =>
      stockCountService.upsertLine(current.id, {
        productId: l.productId,
        countedQty: patch.countedQty ?? l.countedQty,
        reason: patch.reason ?? l.reason ?? null,
        expiryDate: patch.expiryDate !== undefined ? (patch.expiryDate || null) : (l.expiryDate || null),
      })
    );

  const act = async (fn, text) => {
    const res = await run(fn, text);
    if (res) {
      loadList();
      loadShrinkage();
    }
    return res;
  };

  const productCategory = useMemo(() => new Map(products.map((p) => [p.id, p.category])), [products]);
  const lineNeedsExpiry = (l) => requiresExpiry(productCategory.get(l.productId));

  const lines = useMemo(() => current?.lines || [], [current]);
  const totals = useMemo(() => {
    let value = 0;
    let diffLines = 0;
    let shortageLines = 0;
    let shortageQty = 0;
    let surplusLines = 0;
    let surplusQty = 0;
    for (const l of lines) {
      const d = l.countedQty - l.systemQty;
      if (d !== 0) diffLines += 1;
      if (d < 0) {
        shortageLines += 1;
        shortageQty += Math.abs(d);
      } else if (d > 0) {
        surplusLines += 1;
        surplusQty += d;
      }
      value += d * (Number(l.unitCost) || 0);
    }
    return { value, diffLines, shortageLines, shortageQty, surplusLines, surplusQty };
  }, [lines]);

  const handleApprove = async () => {
    if (!current) return;
    if (totals.diffLines === 0) {
      const ok = await confirmDialog(
        `Tất cả ${lines.length} mặt hàng trong phiếu #${current.id} đều khớp với tồn hệ thống. Chốt phiếu để lưu biên bản xác nhận kiểm kê?`,
        { title: 'Chốt phiếu kiểm kê (Khớp tồn)', confirmText: 'Chốt phiếu', cancelText: 'Không' }
      );
      if (!ok) return;
      await act(() => stockCountService.approve(current.id), 'Đã chốt phiếu kiểm kê: tồn kho thực tế khớp sổ sách');
      return;
    }

    const missingReason = lines.find((l) => l.countedQty !== l.systemQty && !l.reason);
    if (missingReason) {
      setMessage({ error: true, text: `Chọn lý do chênh lệch cho "${missingReason.productName}" trước khi duyệt` });
      return;
    }
    const missingSurplusExpiry = lines.find((l) => l.countedQty - l.systemQty > 0 && lineNeedsExpiry(l) && !l.expiryDate);
    if (missingSurplusExpiry) {
      const cat = productCategory.get(missingSurplusExpiry.productId) || '';
      setMessage({
        error: true,
        text: `"${missingSurplusExpiry.productName}" (danh mục "${cat}") đếm dư nên bắt buộc nhập Hạn dùng cho phiếu nhập điều chỉnh`,
      });
      return;
    }

    const summaryParts = [];
    if (totals.shortageLines > 0) {
      summaryParts.push(`• Xuất hủy / trừ hao hụt: ${totals.shortageLines} mặt hàng (-${totals.shortageQty} đơn vị)`);
    }
    if (totals.surplusLines > 0) {
      summaryParts.push(`• Tự động lập Phiếu nhập kho điều chỉnh: ${totals.surplusLines} mặt hàng (+${totals.surplusQty} đơn vị)`);
    }
    summaryParts.push('Tồn kho trên máy sẽ được đồng bộ về đúng số thực đếm.');

    const ok = await confirmDialog(summaryParts.join('\n'), {
      title: `Duyệt & đồng bộ phiếu kiểm kê #${current.id}`,
      confirmText: 'Duyệt & Đồng bộ',
      cancelText: 'Không',
    });
    if (!ok) return;

    const res = await act(() => stockCountService.approve(current.id));
    if (res) {
      if (res.adjustmentStockInId) {
        emitDataChange(DATA_EVENTS.STOCK_IN_CHANGED, {
          branchId: res.branchId,
          stockInId: res.adjustmentStockInId,
        });
        setMessage({
          text: `Đã duyệt & đồng bộ tồn kho: tự động lập phiếu nhập kho điều chỉnh #NK-${res.adjustmentStockInId} cho hàng đếm dư`,
        });
      } else {
        setMessage({ text: 'Đã duyệt xuất hao hụt và đồng bộ tồn kho về số thực đếm' });
      }
    }
  };

  const todayMin = (() => {
    const d = new Date();
    return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
  })();

  const lineColumns = [
    {
      key: 'productName',
      title: 'Sản phẩm',
      render: (v, l) => (
        <div>
          <div>{v}</div>
          <div className="mp-muted">{l.barcode}</div>
        </div>
      ),
    },
    { key: 'systemQty', title: 'Tồn hệ thống', align: 'right', width: 110 },
    {
      key: 'countedQty',
      title: 'Đếm được',
      align: 'right',
      width: 120,
      render: (v, l) =>
        editable ? (
          <input
            type="number"
            min={0}
            className="mp-input mp-qty"
            defaultValue={v}
            key={`${l.productId}-${v}`}
            aria-label={`Số đếm được ${l.productName}`}
            onFocus={(e) => e.target.select()}
            onBlur={(e) => Number(e.target.value) !== v && setLine(l, { countedQty: Math.max(0, Math.floor(Number(e.target.value) || 0)) })}
          />
        ) : (
          v
        ),
    },
    {
      key: 'difference',
      title: 'Chênh lệch',
      align: 'right',
      width: 100,
      render: (_, l) => {
        const d = l.countedQty - l.systemQty;
        return <span className={d < 0 ? 'mp-diff-neg' : d > 0 ? 'mp-diff-pos' : ''}>{d > 0 ? `+${d}` : d}</span>;
      },
    },
    {
      key: 'reason',
      title: 'Lý do',
      width: 190,
      render: (v, l) => {
        const d = l.countedQty - l.systemQty;
        if (d === 0) return <span className="mp-muted">—</span>;
        return editable ? (
          <select
            className="mp-select"
            value={v || ''}
            onChange={(e) => setLine(l, { reason: e.target.value })}
            aria-label={`Lý do chênh lệch ${l.productName}`}
          >
            <option value="">Chọn lý do...</option>
            {reasons.map((r) => (
              <option key={r.value} value={r.value}>{r.label}</option>
            ))}
          </select>
        ) : (
          reasons.find((r) => r.value === v)?.label || v || '—'
        );
      },
    },
    {
      key: 'expiryDate',
      title: 'Hạn dùng (hàng dư)',
      width: 155,
      render: (v, l) => {
        const d = l.countedQty - l.systemQty;
        if (d <= 0) return <span className="mp-muted">—</span>;
        const needExp = lineNeedsExpiry(l);
        const missExp = needExp && !v;
        return editable ? (
          <div>
            <input
              type="date"
              className="mp-input"
              min={todayMin}
              value={v || ''}
              style={missExp ? { borderColor: 'var(--danger-600)' } : undefined}
              aria-label={`Hạn dùng hàng dư ${l.productName}`}
              title={needExp ? 'Bắt buộc nhập hạn dùng cho hàng dư thuộc danh mục này' : 'Tùy chọn: khai hạn dùng cho số hàng thừa'}
              onChange={(e) => setLine(l, { expiryDate: e.target.value || null })}
            />
            <div className="mp-muted" style={missExp ? { color: 'var(--danger-600)' } : undefined}>
              {needExp ? (missExp ? 'Bắt buộc HSD *' : '') : 'Không bắt buộc'}
            </div>
          </div>
        ) : v ? (
          new Date(v).toLocaleDateString('vi-VN')
        ) : (
          <span className="mp-muted">—</span>
        );
      },
    },
    ...(editable
      ? [
          {
            key: 'remove',
            title: '',
            width: 60,
            render: (_, l) => (
              <Button size="sm" variant="ghost" onClick={() => run(() => stockCountService.removeLine(current.id, l.productId))}>
                Xóa
              </Button>
            ),
          },
        ]
      : []),
  ];

  const listColumns = [
    { key: 'id', title: 'Phiếu', width: 64, render: (v) => <strong>#{v}</strong> },
    {
      key: 'createdAt',
      title: 'Ngày tạo',
      render: (v, c) => (
        <div>
          <div className="mp-nowrap">{formatDateTime(v)}</div>
          {c.note && <div className="mp-muted">{c.note}</div>}
        </div>
      ),
    },
    { key: 'lines', title: 'Mặt hàng', align: 'right', width: 90, render: (v) => (v || []).length },
    {
      key: 'status',
      title: 'Trạng thái',
      width: 120,
      render: (v) => (
        <span className="mp-nowrap">
          <Badge variant={STATUS[v]?.variant}>{STATUS[v]?.label || v}</Badge>
        </span>
      ),
    },
  ];

  return (
    <div className="mp-page">
      <header className="page-header">
        <h1 className="page-title">Kiểm kê kho</h1>
        <span className="page-subtitle">
          {branchName ? `${branchName} · ` : ''}Đếm hàng thực tế, ghi lý do chênh lệch (hỏng, hết hạn, mất...) và để quản lý duyệt điều chỉnh tồn
        </span>
      </header>

      <div className="mp-content">
        {shrinkage && (
          <div className="mp-card mp-card-pad mp-summary">
            <span>
              Hao hụt tháng này (giá vốn): <strong className="mp-diff-neg">{formatCurrency(shrinkage.totalLoss)}</strong>
            </span>
            <span>
              Dư so với sổ: <strong className="mp-diff-pos">{formatCurrency(shrinkage.totalGain)}</strong>
            </span>
            {(shrinkage.byReason || []).map((r) => (
              <span key={r.reason || 'none'} className="mp-muted">
                {r.label}: {r.quantity > 0 ? `+${r.quantity}` : r.quantity} ({formatCurrency(r.value)})
              </span>
            ))}
          </div>
        )}

        {message && (
          <div className={`mp-card mp-card-pad ${message.error ? 'mp-diff-neg' : ''}`} role="status">
            {message.text}
          </div>
        )}

        <div className="mp-split">
          <div className="mp-card">
            <div className="mp-card-head">
              <strong>Phiếu kiểm kê</strong>
              <span className="mp-muted">
                {filter.filtered.length !== counts.length ? `${filter.filtered.length} / ${counts.length} phiếu` : `${counts.length} phiếu`}
              </span>
            </div>
            <div className="mp-card-pad" style={{ display: 'flex', gap: 8, borderBottom: '1px solid var(--border-subtle)' }}>
              <input
                className="mp-input"
                style={{ flex: 1 }}
                placeholder="Ghi chú (vd. Kiểm kê cuối tháng)"
                value={note}
                onChange={(e) => setNote(e.target.value)}
              />
              <Button variant="primary" onClick={createCount} disabled={busy}>Tạo phiếu</Button>
            </div>

            <DateRangeFilterBar
              filter={filter}
              statusOptions={COUNT_STATUS_OPTIONS}
              placeholder="Tìm theo #phiếu, ghi chú, người tạo..."
              noun="phiếu"
              openLabel="phiếu chưa duyệt"
            />

            <Table
              columns={listColumns}
              data={filter.filtered}
              onRowClick={open}
              selectedKey={current?.id}
              className="mp-flush-table"
              emptyText={counts.length === 0 ? 'Chưa có phiếu kiểm kê' : 'Không tìm thấy phiếu phù hợp bộ lọc'}
              maxHeight="55vh"
            />
          </div>

          <div className="mp-card">
            {!current ? (
              <div className="mp-empty-state">
                <strong>Chưa chọn phiếu kiểm kê</strong>
                <span>Chọn một phiếu trong danh sách bên trái hoặc tạo phiếu mới để bắt đầu đếm hàng.</span>
              </div>
            ) : (
              <>
                <div className="mp-toolbar" style={{ border: 'none', borderRadius: 0 }}>
                  <div className="mp-toolbar-left">
                    <strong>Phiếu #{current.id}</strong>
                    <Badge variant={STATUS[current.status]?.variant}>{STATUS[current.status]?.label}</Badge>
                    {current.note && <span className="mp-muted">{current.note}</span>}
                    <span className="mp-muted">
                      Tạo bởi {current.createdByName || '—'}
                      {current.approvedByName ? ` · duyệt bởi ${current.approvedByName}` : ''}
                    </span>
                    {current.adjustmentStockInId && (
                      <Button
                        size="sm"
                        variant="ghost"
                        onClick={() => navigate('/inventory', { state: { openStockInId: current.adjustmentStockInId } })}
                        title="Mở phiếu nhập kho điều chỉnh tự sinh từ lượng hàng dư"
                      >
                        Phiếu nhập điều chỉnh #NK-{current.adjustmentStockInId} →
                      </Button>
                    )}
                  </div>
                  <div className="mp-actions">
                    {editable && (
                      <Button variant="secondary" disabled={busy || lines.length === 0}
                        onClick={() => act(() => stockCountService.submit(current.id), 'Đã gửi quản lý duyệt')}>
                        Gửi duyệt
                      </Button>
                    )}
                    {canApprove && (current.status === 'SUBMITTED' || current.status === 'DRAFT') && (
                      <Button variant="primary" disabled={busy || lines.length === 0}
                        onClick={handleApprove}>
                        {totals.diffLines === 0 ? 'Chốt phiếu (Khớp tồn)' : 'Duyệt & Đồng bộ kho'}
                      </Button>
                    )}
                    {(current.status === 'DRAFT' || current.status === 'SUBMITTED') && (
                      <Button variant="ghost" disabled={busy}
                        onClick={() => act(() => stockCountService.cancel(current.id), 'Đã hủy phiếu')}>
                        Hủy phiếu
                      </Button>
                    )}
                  </div>
                </div>

                {editable && (
                  <form onSubmit={handleScan} className="mp-card-pad" style={{ display: 'flex', gap: 8, borderTop: '1px solid var(--border-subtle)' }}>
                    <input
                      ref={scanRef}
                      className="mp-input"
                      style={{ flex: 1 }}
                      list="stockcount-products"
                      placeholder="Quét mã vạch hoặc gõ tên sản phẩm rồi Enter (mỗi lần +1)"
                      value={scan}
                      onChange={(e) => setScan(e.target.value)}
                      aria-label="Quét mã vạch"
                    />
                    <datalist id="stockcount-products">
                      {products.slice(0, 2000).map((p) => (
                        <option key={p.id} value={p.name}>{p.barcode}</option>
                      ))}
                    </datalist>
                    <Button type="submit" variant="secondary" disabled={busy || !scan.trim()}>Thêm</Button>
                  </form>
                )}

                <Table columns={lineColumns} data={lines} rowKey="productId" className="mp-flush-table" emptyText="Chưa đếm mặt hàng nào" maxHeight="55vh" />

                <div className="mp-pager">
                  <span className="mp-muted">
                    {lines.length} mặt hàng · {totals.diffLines} dòng lệch
                  </span>
                  <span>
                    Giá trị chênh lệch:{' '}
                    <strong className={totals.value < 0 ? 'mp-diff-neg' : totals.value > 0 ? 'mp-diff-pos' : ''}>
                      {formatCurrency(current.varianceValue ?? totals.value)}
                    </strong>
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
