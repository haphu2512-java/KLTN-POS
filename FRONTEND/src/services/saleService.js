import api from './api';

export const saleService = {
  async getInvoices(branchId) {
    const res = await api.get('/invoices', { params: { branchId: branchId || undefined } });
    return Array.isArray(res) ? res : (res?.data || []);
  },

  /** Hóa đơn mới nhất của chi nhánh (phân trang ở server, không tải toàn bộ lịch sử) */
  async getRecentInvoices(branchId, size = 50) {
    const res = await api.get('/invoices', { params: { branchId: branchId || undefined, page: 0, size } });
    const data = res?.data !== undefined ? res.data : res;
    return Array.isArray(data) ? data : (data?.content || []);
  },

  async getInvoiceById(id) {
    const res = await api.get(`/invoices/${id}`);
    return res?.data !== undefined ? res.data : res;
  },

  async createInvoice(invoiceData) {
    const res = await api.post('/invoices', invoiceData);
    return res?.data !== undefined ? res.data : res;
  },

  /** Thông tin hoàn trả: { invoice, returns, returnDays, deadline, overdue, approvalRequired } */
  async getReturnInfo(id) {
    const res = await api.get(`/invoices/${id}/return-info`);
    return res?.data !== undefined ? res.data : res;
  },

  /** Hoàn trả từng món: items [{ detailId, quantity }] (rỗng = trả hết), restock=false ghi hao hụt kiểm kê. Trả { invoice, invoiceReturn } */
  async createReturn(id, { items, reason, approvalToken, restock = true, lossReason = null }) {
    const res = await api.post(`/invoices/${id}/returns`, {
      items,
      reason,
      approvalToken,
      restock,
      lossReason: restock ? null : (lossReason || 'DAMAGED'),
    });
    return res?.data !== undefined ? res.data : res;
  },

  async refundInvoice(id, reason = '') {
    const res = await api.post(`/invoices/${id}/refund`, { reason });
    return res?.data !== undefined ? res.data : res;
  },
};
