import { describe, expect, it } from 'vitest';
import { defaultShelfLifeDays, requiresExpiry, suggestedExpiryDate } from '../categoryExpiry';

describe('categoryExpiry', () => {
  it('bắt buộc hạn sử dụng cho thực phẩm, đồ uống, tươi sống và hóa mỹ phẩm', () => {
    for (const cat of ['Sữa tươi', 'Bánh quy', 'Thịt heo', 'Rau lá tươi', 'Nước ngọt', 'Dầu ăn', 'Hóa mỹ phẩm']) {
      expect(requiresExpiry(cat)).toBe(true);
      expect(defaultShelfLifeDays(cat)).toBeGreaterThan(0);
    }
  });

  it('không bắt buộc hạn sử dụng cho giấy vệ sinh, túi rác, đồ gia dụng và danh mục Khác', () => {
    for (const cat of [null, '', 'Khác', 'Giấy vệ sinh & Khăn giấy', 'Màng bọc & Túi rác', 'Đồ gia dụng']) {
      expect(requiresExpiry(cat)).toBe(false);
      expect(defaultShelfLifeDays(cat)).toBe(0);
      expect(suggestedExpiryDate(cat)).toBe('');
    }
  });

  it('gợi ý hạn dùng ngắn cho hàng tươi sống và dài cho đồ khô / hóa mỹ phẩm', () => {
    const base = new Date(2026, 11, 18); // 18/12/2026
    expect(defaultShelfLifeDays('Rau lá tươi')).toBe(7);
    expect(suggestedExpiryDate('Rau lá tươi', base)).toBe('2026-12-25');
    expect(defaultShelfLifeDays('Sữa chua')).toBe(45);
    expect(defaultShelfLifeDays('Mì ăn liền')).toBe(180);
    expect(defaultShelfLifeDays('Dầu gội & Xả tóc')).toBe(730);
  });
});
