import api from './api';

export const inventoryService = {
  async getBranchInventory(branchId) {
    const res = await api.get('/inventory', { params: { branchId } });
    return Array.isArray(res) ? res : (res?.data || []);
  },

  async getLowStock(branchId) {
    const res = await api.get('/inventory/low-stock', { params: { branchId } });
    return Array.isArray(res) ? res : (res?.data || []);
  },

  async getProductInventory(branchId, productId) {
    const res = await api.get('/inventory/product', { params: { productId, branchId } });
    return res?.data !== undefined ? res.data : res;
  },

  // Danh sách phiếu điều chuyển kho liên quan đến chi nhánh
  async listTransfers(branchId) {
    const res = await api.get('/inventory/transfers', { params: { branchId: branchId || undefined } });
    return Array.isArray(res) ? res : (res?.data || []);
  },

  // Bước 1: Chi nhánh xuất tạo phiếu IN_TRANSIT (trừ kho A, chưa cộng kho B)
  // clientRequestId: gửi lại cùng mã (sau timeout) thì máy chủ không trừ kho lần hai
  async transfer({ productId, quantity, toBranchId, note, clientRequestId }) {
    const res = await api.post('/inventory/transfer', { productId, quantity, toBranchId, note, clientRequestId });
    return res?.data !== undefined ? res.data : res;
  },

  // Bước 2: Chi nhánh nhận xác nhận số lượng thực nhận (đủ hoặc thiếu)
  async receiveTransfer(id, { receivedQuantity, lossReason, note }) {
    const res = await api.post(`/inventory/transfers/${id}/receive`, {
      receivedQuantity,
      lossReason: lossReason || null,
      note: note || null,
    });
    return res?.data !== undefined ? res.data : res;
  },

  // Chi nhánh xuất hủy phiếu đang vận chuyển (hoàn tồn về kho xuất)
  async cancelTransfer(id) {
    const res = await api.post(`/inventory/transfers/${id}/cancel`);
    return res?.data !== undefined ? res.data : res;
  },
};
