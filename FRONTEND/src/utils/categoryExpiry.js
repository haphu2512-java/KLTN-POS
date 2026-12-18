/**
 * Quy tắc bắt buộc Hạn sử dụng theo danh mục hàng hóa khi nhập kho / nhận hàng / kiểm kê dư.
 * Đồng bộ 1-1 với `CategoryExpiryRule.java` ở Backend.
 */

const EXEMPT_EXACT = new Set([
  '',
  'khác',
  'chưa phân loại',
  'chưa có danh mục',
  'giấy vệ sinh & khăn giấy',
  'màng bọc & túi rác',
]);

const EXEMPT_KEYWORDS = [
  'gia dụng',
  'dụng cụ',
  'văn phòng phẩm',
  'phụ kiện',
  'điện gia dụng',
  'túi rác',
  'màng bọc',
  'giấy vệ sinh',
  'khăn giấy khô',
];

/** Danh mục này có bắt buộc nhập hạn sử dụng khi đưa hàng vào kho hay không */
export function requiresExpiry(category) {
  if (!category) return false;
  const norm = String(category).trim().toLowerCase();
  if (EXEMPT_EXACT.has(norm)) return false;
  return !EXEMPT_KEYWORDS.some((kw) => norm.includes(kw));
}

/** Số ngày hạn sử dụng gợi ý tiêu chuẩn theo nhóm ngành hàng (chỉ trả số > 0 cho danh mục cần HSD) */
export function defaultShelfLifeDays(category) {
  if (!requiresExpiry(category)) return 0;
  const c = String(category).trim().toLowerCase();

  // Hàng tươi sống ngắn ngày (thịt, cá, rau tươi, lẩu/tiệc tươi)
  if (
    c.startsWith('rau ') ||
    c.startsWith('thịt') ||
    c.includes('cá, hải sản') ||
    c === 'món canh & lẩu' ||
    c === 'tiệc tại gia'
  ) {
    return 7;
  }

  // Trứng, củ quả, trái cây tươi
  if (c.startsWith('trứng') || c === 'củ, quả tươi' || c === 'trái cây tươi') {
    return 15;
  }

  // Sữa chua, tráng miệng lạnh
  if (c.startsWith('sữa chua') || c === 'tráng miệng') {
    return 45;
  }

  // Sữa tươi, sữa hạt, bánh bông lan
  if (c === 'sữa tươi' || c === 'sữa & bơ' || c.startsWith('sữa hạt') || c === 'bánh bông lan') {
    return 150;
  }

  // Bánh kẹo, socola, mì/phở/hủ tiếu/cháo, đồ ăn vặt, hạt sấy, ngũ cốc
  if (
    c.startsWith('bánh') ||
    c.startsWith('kẹo') ||
    c === 'socola' ||
    c === 'mì ăn liền' ||
    c.includes('hủ tiếu') ||
    c.includes('phở, bún') ||
    c.startsWith('cháo') ||
    c === 'thực phẩm khô' ||
    c.startsWith('hạt khô') ||
    c === 'trái cây sấy' ||
    c === 'rong biển' ||
    c.includes('cơm cháy') ||
    c.startsWith('ngũ cốc') ||
    c === 'khô chế biến sẵn'
  ) {
    return 180;
  }

  // Hóa mỹ phẩm, chăm sóc cá nhân, giặt tẩy
  if (
    c === 'hóa mỹ phẩm' ||
    c.includes('dầu gội') ||
    c === 'sữa tắm' ||
    c === 'kem đánh răng' ||
    c === 'nước xả vải' ||
    c === 'nước rửa chén' ||
    c.includes('bột giặt')
  ) {
    return 730;
  }

  // Đồ uống, bia, cà phê, trà, sữa bột, gia vị, dầu ăn, gạo nếp, đậu nấm...
  return 365;
}

/** Chuỗi ngày YYYY-MM-DD (theo giờ máy local) cộng thêm `days` từ hôm nay; trả '' nếu danh mục không cần HSD */
export function suggestedExpiryDate(category, baseDate = new Date()) {
  const days = defaultShelfLifeDays(category);
  if (days <= 0) return '';
  const d = new Date(baseDate.getFullYear(), baseDate.getMonth(), baseDate.getDate() + days);
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
}
