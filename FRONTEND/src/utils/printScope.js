/**
 * In trang với luật CSS in riêng cho từng màn hình.
 * Gắn class tạm lên <body> (vd. `printing-barcode`) rồi mới gọi window.print(), sau khi in xong thì gỡ.
 * Nhờ vậy `@media print { body.printing-xxx * { visibility: hidden } }` của một màn hình
 * không làm trắng bản in của màn hình khác (vd. In báo cáo).
 */
export function printWithScope(className) {
  const body = document.body;
  const cleanup = () => body.classList.remove(className);
  body.classList.add(className);
  window.addEventListener('afterprint', cleanup, { once: true });
  window.print();
}
