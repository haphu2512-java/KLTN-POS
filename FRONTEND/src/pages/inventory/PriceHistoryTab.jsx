import { useEffect, useMemo, useState } from 'react';
import { Badge, Button, Table } from '../../components/common';
import { productService } from '../../services/productService';
import { formatCurrency, formatDateTime } from '../../utils/formatters';

const SOURCE_LABELS = {
  INIT: { label: 'Khởi tạo', variant: 'neutral' },
  PRODUCT_CREATE: { label: 'Tạo sản phẩm', variant: 'brand' },
  PRODUCT_UPDATE: { label: 'Sửa sản phẩm', variant: 'warning' },
  STOCK_IN: { label: 'Nhập kho', variant: 'success' },
};

/**
 * Tab Nhật ký giá trong trang Kho hàng:
 * Theo dõi lịch sử thay đổi giá vốn & giá bán của sản phẩm theo dạng khoảng thời gian hiệu lực:
 * "Từ dd/MM/yyyy HH:mm → dd/MM/yyyy HH:mm" (hoặc "→ Hiện tại" đối với mức giá đang áp dụng).
 */
export default function PriceHistoryTab({ reloadKey = 0 }) {
  const [rows, setRows] = useState([]);
  const [loading, setLoading] = useState(true);
  const [keyword, setKeyword] = useState('');
  const [appliedKeyword, setAppliedKeyword] = useState('');
  const [statusFilter, setStatusFilter] = useState('ALL'); // 'ALL' | 'ACTIVE' | 'OLD'
  const [sourceFilter, setSourceFilter] = useState('ALL');
  const [refreshTick, setRefreshTick] = useState(0);

  useEffect(() => {
    let alive = true;
    // eslint-disable-next-line react-hooks/set-state-in-effect
    setLoading(true);
    productService
      .getPriceHistory({ keyword: appliedKeyword })
      .then((data) => {
        if (alive) setRows(Array.isArray(data) ? data : []);
      })
      .catch(() => {
        if (alive) setRows([]);
      })
      .finally(() => {
        if (alive) setLoading(false);
      });
    return () => {
      alive = false;
    };
  }, [appliedKeyword, reloadKey, refreshTick]);

  const filtered = useMemo(() => {
    return rows.filter((r) => {
      if (statusFilter === 'ACTIVE' && r.effectiveTo != null) return false;
      if (statusFilter === 'OLD' && r.effectiveTo == null) return false;
      if (sourceFilter !== 'ALL' && r.source !== sourceFilter) return false;
      return true;
    });
  }, [rows, statusFilter, sourceFilter]);

  const handleSearch = (e) => {
    e.preventDefault();
    setAppliedKeyword(keyword);
  };

  const columns = [
    {
      key: 'productName',
      title: 'Sản phẩm',
      render: (val, r) => (
        <div>
          <div className="font-medium">{val || `SP #${r.productId}`}</div>
          <div className="text-muted" style={{ fontSize: 12 }}>
            {r.barcode || '—'}
            {r.unit ? ` · ĐVT: ${r.unit}` : ''}
          </div>
        </div>
      ),
    },
    {
      key: 'costPrice',
      title: 'Giá vốn',
      width: '130px',
      align: 'right',
      render: (val) => (
        <span className="tabular-nums font-medium">
          {val != null ? formatCurrency(val) : '—'}
        </span>
      ),
    },
    {
      key: 'salePrice',
      title: 'Giá bán',
      width: '130px',
      align: 'right',
      render: (val) => (
        <span className="tabular-nums font-bold text-success">
          {formatCurrency(val || 0)}
        </span>
      ),
    },
    {
      key: 'effectiveFrom',
      title: 'Thời gian áp dụng',
      width: '290px',
      render: (_, r) => {
        const active = r.effectiveTo == null;
        return (
          <div style={{ display: 'flex', flexDirection: 'column', gap: 3 }}>
            <div className="tabular-nums" style={{ fontSize: 12 }}>
              Từ <strong>{r.effectiveFrom ? formatDateTime(r.effectiveFrom) : '—'}</strong>
              {' → '}
              {active ? (
                <strong style={{ color: 'var(--success-700, #15803d)' }}>Hiện tại</strong>
              ) : (
                <strong>{formatDateTime(r.effectiveTo)}</strong>
              )}
            </div>
            <div>
              <Badge variant={active ? 'success' : 'neutral'}>
                {active ? 'Đang áp dụng' : 'Giá cũ'}
              </Badge>
            </div>
          </div>
        );
      },
    },
    {
      key: 'source',
      title: 'Nguồn & Ghi chú',
      width: '220px',
      render: (val, r) => {
        const meta = SOURCE_LABELS[val] || { label: val || 'Khác', variant: 'neutral' };
        return (
          <div style={{ display: 'flex', flexDirection: 'column', gap: 2 }}>
            <div><Badge variant={meta.variant}>{meta.label}</Badge></div>
            {r.note && <div className="text-muted" style={{ fontSize: 12 }}>{r.note}</div>}
          </div>
        );
      },
    },
    {
      key: 'changedByName',
      title: 'Người đổi',
      width: '130px',
      render: (val) => <span style={{ fontSize: 12 }}>{val || '—'}</span>,
    },
  ];

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: '12px' }}>
      <form
        onSubmit={handleSearch}
        style={{ display: 'flex', flexWrap: 'wrap', gap: '8px', alignItems: 'center' }}
      >
        <input
          type="text"
          className="inv-search-input"
          style={{ minWidth: '240px', flex: 1, height: '34px', padding: '0 10px', borderRadius: '6px', border: '1px solid var(--border-subtle)', background: 'var(--bg-surface)' }}
          placeholder="Tìm theo tên sản phẩm hoặc mã vạch..."
          value={keyword}
          onChange={(e) => setKeyword(e.target.value)}
        />
        <select
          className="inv-select"
          value={statusFilter}
          onChange={(e) => setStatusFilter(e.target.value)}
          aria-label="Lọc trạng thái giá"
        >
          <option value="ALL">Mọi trạng thái</option>
          <option value="ACTIVE">Đang áp dụng</option>
          <option value="OLD">Giá cũ</option>
        </select>
        <select
          className="inv-select"
          value={sourceFilter}
          onChange={(e) => setSourceFilter(e.target.value)}
          aria-label="Lọc nguồn đổi giá"
        >
          <option value="ALL">Mọi nguồn</option>
          <option value="PRODUCT_UPDATE">Sửa sản phẩm</option>
          <option value="STOCK_IN">Nhập kho</option>
          <option value="PRODUCT_CREATE">Tạo sản phẩm</option>
          <option value="INIT">Khởi tạo</option>
        </select>
        <Button type="submit" size="sm" variant="primary">Tìm kiếm</Button>
        <Button
          type="button"
          size="sm"
          variant="secondary"
          onClick={() => {
            setKeyword('');
            setAppliedKeyword('');
            setStatusFilter('ALL');
            setSourceFilter('ALL');
            setRefreshTick((t) => t + 1);
          }}
        >
          Làm mới
        </Button>
      </form>

      <Table
        columns={columns}
        data={filtered}
        loading={loading}
        loadingText="Đang tải nhật ký giá..."
        emptyText="Chưa có dữ liệu nhật ký giá phù hợp"
      />
    </div>
  );
}
