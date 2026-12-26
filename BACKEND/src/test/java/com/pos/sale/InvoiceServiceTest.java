package com.pos.sale;

import com.pos.approval.ApprovalService;
import com.pos.branch.Branch;
import com.pos.branch.BranchRepository;
import com.pos.common.BusinessException;
import com.pos.customer.Customer;
import com.pos.customer.CustomerRepository;
import com.pos.inventory.InventoryService;
import com.pos.loyalty.LoyaltyPolicy;
import com.pos.loyalty.LoyaltyService;
import com.pos.loyalty.PointTransactionRepository;
import com.pos.product.Product;
import com.pos.product.ProductRepository;
import com.pos.promotion.PromotionService;
import com.pos.shift.ShiftService;
import com.pos.stockcount.AdjustmentReason;
import com.pos.stockcount.StockCount;
import com.pos.stockcount.StockCountRepository;
import com.pos.stockcount.StockCountStatus;
import com.pos.user.Role;
import com.pos.user.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class InvoiceServiceTest {

    @Mock
    private InvoiceRepository invoiceRepository;

    @Mock
    private BranchRepository branchRepository;

    @Mock
    private CustomerRepository customerRepository;

    @Mock
    private ProductRepository productRepository;

    @Mock
    private InventoryService inventoryService;

    @Mock
    private ShiftService shiftService;

    @Mock
    private ApprovalService approvalService;

    @Mock
    private PointTransactionRepository pointTransactionRepository;

    @Mock
    private PromotionService promotionService;

    @Mock
    private InvoiceReturnRepository invoiceReturnRepository;

    @Mock
    private StockCountRepository stockCountRepository;

    private InvoiceService invoiceService;

    @BeforeEach
    void setUp() {
        // Dùng LoyaltyService thật (quy tắc mặc định) trên repository mock để kiểm tra đúng câu lệnh cộng/trừ điểm
        LoyaltyService loyaltyService = new LoyaltyService(customerRepository, pointTransactionRepository,
                new LoyaltyPolicy(BigDecimal.valueOf(10000), BigDecimal.valueOf(1000), BigDecimal.valueOf(50), 10));
        invoiceService = new InvoiceService(invoiceRepository, branchRepository, customerRepository, productRepository,
                inventoryService, shiftService, approvalService, loyaltyService, promotionService,
                invoiceReturnRepository, stockCountRepository);
    }

    private final User cashier = User.builder().id(7L).username("cashier").role(Role.STAFF).currentBranchId(1L).build();
    private final User manager = User.builder().id(8L).username("manager").role(Role.MANAGER).currentBranchId(1L).build();

    private Product milk() {
        return Product.builder().id(1L).name("Sữa tươi Vinamilk")
                .costPrice(BigDecimal.valueOf(28000)).salePrice(BigDecimal.valueOf(36000)).build();
    }

    private InvoiceRequest cashRequest(BigDecimal unitPrice, BigDecimal discount, BigDecimal received) {
        InvoiceRequest.Item item = new InvoiceRequest.Item();
        item.setProductId(1L);
        item.setQuantity(2);
        item.setUnitPrice(unitPrice);

        InvoiceRequest req = new InvoiceRequest();
        req.setBranchId(1L);
        req.setDiscount(discount);
        req.setPaymentMethod(PaymentMethod.CASH);
        req.setReceivedAmount(received);
        req.setItems(List.of(item));
        return req;
    }

    @Test
    @DisplayName("Tạo hóa đơn thành công: tính đúng tổng tiền, trừ kho nguyên tử và tích điểm khách hàng")
    void testCreateInvoiceSuccess() {
        Branch branch = Branch.builder().id(1L).name("Chi nhánh 1").build();
        Customer customer = Customer.builder().id(1L).name("Anh Nam").points(10).build();
        Product product = Product.builder()
                .id(1L)
                .name("Sữa tươi Vinamilk")
                .salePrice(BigDecimal.valueOf(36000))
                .build();

        when(branchRepository.findById(1L)).thenReturn(Optional.of(branch));
        when(customerRepository.findById(1L)).thenReturn(Optional.of(customer));
        when(productRepository.findById(1L)).thenReturn(Optional.of(product));
        doNothing().when(inventoryService).deductStockAtomic(1L, 1L, 2);

        when(invoiceRepository.save(any(Invoice.class))).thenAnswer(invocation -> invocation.getArgument(0));

        InvoiceRequest.Item item = new InvoiceRequest.Item();
        item.setProductId(1L);
        item.setQuantity(2);
        item.setUnitPrice(BigDecimal.valueOf(36000));

        InvoiceRequest req = new InvoiceRequest();
        req.setBranchId(1L);
        req.setCustomerId(1L);
        req.setEmployeeId(1L);
        req.setPaymentMethod(PaymentMethod.CASH);
        req.setReceivedAmount(BigDecimal.valueOf(100000));
        req.setItems(List.of(item));

        Invoice invoice = invoiceService.createInvoice(req, cashier);

        assertNotNull(invoice);
        // Nhân viên lấy từ tài khoản đăng nhập, không lấy employeeId client gửi lên
        assertEquals(7L, invoice.getEmployeeId());
        // Subtotal = 36000 * 2 = 72000. Total = 72000.
        assertEquals(BigDecimal.valueOf(72000), invoice.getSubtotal());
        assertEquals(BigDecimal.valueOf(72000), invoice.getTotalAmount());
        // Change = 100000 - 72000 = 28000
        assertEquals(BigDecimal.valueOf(28000), invoice.getChangeAmount());

        // Verify atomic deduction called for 2 items
        verify(inventoryService).deductStockAtomic(1L, 1L, 2);
        // Verify atomic customer points updated (+7 points for 72,000 VND)
        verify(customerRepository).addPoints(1L, 7);
    }

    @Test
    @DisplayName("Ném BusinessException khi chi nhánh không tồn tại")
    void testCreateInvoiceBranchNotFound() {
        when(branchRepository.findById(99L)).thenReturn(Optional.empty());

        InvoiceRequest req = new InvoiceRequest();
        req.setBranchId(99L);
        req.setItems(List.of());

        User admin = User.builder().id(1L).role(Role.ADMIN).currentBranchId(99L).build();
        assertThrows(BusinessException.class, () -> invoiceService.createInvoice(req, admin));
    }

    @Test
    @DisplayName("Thu ngân không được bán khác giá niêm yết")
    void testCashierCannotOverridePrice() {
        when(branchRepository.findById(1L)).thenReturn(Optional.of(Branch.builder().id(1L).build()));
        when(productRepository.findById(1L)).thenReturn(Optional.of(milk()));

        InvoiceRequest req = cashRequest(BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.valueOf(100000));

        BusinessException ex = assertThrows(BusinessException.class, () -> invoiceService.createInvoice(req, cashier));
        assertEquals("PRICE_OVERRIDE_FORBIDDEN", ex.getCode());
        verify(inventoryService, never()).deductStockAtomic(anyLong(), anyLong(), anyInt());
    }

    @Test
    @DisplayName("Quản lý được phép bán khác giá niêm yết")
    void testManagerCanOverridePrice() {
        when(branchRepository.findById(1L)).thenReturn(Optional.of(Branch.builder().id(1L).build()));
        when(productRepository.findById(1L)).thenReturn(Optional.of(milk()));
        when(invoiceRepository.save(any(Invoice.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Invoice invoice = invoiceService.createInvoice(
                cashRequest(BigDecimal.valueOf(30000), BigDecimal.ZERO, BigDecimal.valueOf(60000)), manager);

        assertEquals(BigDecimal.valueOf(60000), invoice.getTotalAmount());
        // Giá vốn lúc bán được lưu lại cho báo cáo lợi nhuận
        assertEquals(BigDecimal.valueOf(28000), invoice.getDetails().get(0).getCostPrice());
    }

    @Test
    @DisplayName("Không gửi giá thì dùng giá niêm yết")
    void testMissingPriceUsesListPrice() {
        when(branchRepository.findById(1L)).thenReturn(Optional.of(Branch.builder().id(1L).build()));
        when(productRepository.findById(1L)).thenReturn(Optional.of(milk()));
        when(invoiceRepository.save(any(Invoice.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Invoice invoice = invoiceService.createInvoice(cashRequest(null, null, null), cashier);

        assertEquals(BigDecimal.valueOf(72000), invoice.getTotalAmount());
    }

    @Test
    @DisplayName("Mọi khoản giảm giá tay (dương hoặc âm) đều bị từ chối ở cả thu ngân và quản lý")
    void testManualDiscountRejected() {
        when(branchRepository.findById(1L)).thenReturn(Optional.of(Branch.builder().id(1L).build()));

        BusinessException positiveCashier = assertThrows(BusinessException.class, () -> invoiceService.createInvoice(
                cashRequest(null, BigDecimal.valueOf(2000), BigDecimal.valueOf(100000)), cashier));
        assertEquals("MANUAL_DISCOUNT_DISABLED", positiveCashier.getCode());

        BusinessException positiveManager = assertThrows(BusinessException.class, () -> invoiceService.createInvoice(
                cashRequest(null, BigDecimal.valueOf(2000), BigDecimal.valueOf(100000)), manager));
        assertEquals("MANUAL_DISCOUNT_DISABLED", positiveManager.getCode());

        BusinessException negative = assertThrows(BusinessException.class, () -> invoiceService.createInvoice(
                cashRequest(null, BigDecimal.valueOf(-1000), BigDecimal.valueOf(100000)), cashier));
        assertEquals("MANUAL_DISCOUNT_DISABLED", negative.getCode());

        verify(invoiceRepository, never()).save(any());
    }

    @Test
    @DisplayName("Tiền mặt khách đưa thiếu bị từ chối")
    void testCashUnderpaymentRejected() {
        when(branchRepository.findById(1L)).thenReturn(Optional.of(Branch.builder().id(1L).build()));
        when(productRepository.findById(1L)).thenReturn(Optional.of(milk()));

        BusinessException ex = assertThrows(BusinessException.class, () -> invoiceService.createInvoice(
                cashRequest(null, BigDecimal.ZERO, BigDecimal.valueOf(50000)), cashier));
        assertEquals("INSUFFICIENT_PAYMENT", ex.getCode());
    }

    @Test
    @DisplayName("Không bán cho chi nhánh khác chi nhánh của phiên đăng nhập, kể cả ADMIN")
    void testCannotSellForOtherBranch() {
        InvoiceRequest req = cashRequest(null, BigDecimal.ZERO, BigDecimal.valueOf(100000));
        req.setBranchId(2L);

        BusinessException ex = assertThrows(BusinessException.class, () -> invoiceService.createInvoice(req, cashier));
        assertEquals("BRANCH_MISMATCH", ex.getCode());

        User admin = User.builder().id(1L).role(Role.ADMIN).currentBranchId(1L).build();
        ex = assertThrows(BusinessException.class, () -> invoiceService.createInvoice(req, admin));
        assertEquals("BRANCH_MISMATCH", ex.getCode());
        verify(inventoryService, never()).deductStockAtomic(anyLong(), anyLong(), anyInt());
    }

    @Test
    @DisplayName("Không gửi branchId: bán tại chi nhánh của phiên đăng nhập")
    void testBranchTakenFromSession() {
        when(branchRepository.findById(1L)).thenReturn(Optional.of(Branch.builder().id(1L).build()));
        when(productRepository.findById(1L)).thenReturn(Optional.of(milk()));
        when(invoiceRepository.save(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));

        InvoiceRequest req = cashRequest(null, BigDecimal.ZERO, BigDecimal.valueOf(100000));
        req.setBranchId(null);

        assertEquals(1L, invoiceService.createInvoice(req, cashier).getBranch().getId());
        verify(inventoryService).deductStockAtomic(1L, 1L, 2);
    }

    @Test
    @DisplayName("Hoàn trả hàng thành công: hoàn kho nguyên tử, thu hồi điểm và đổi trạng thái REFUNDED")
    void testRefundInvoiceSuccess() {
        Branch branch = Branch.builder().id(1L).name("Chi nhánh 1").build();
        Customer customer = Customer.builder().id(1L).name("Anh Nam").points(20).build();
        Product product = Product.builder().id(1L).name("Sữa tươi").build();

        InvoiceDetail detail = InvoiceDetail.builder()
                .product(product)
                .quantity(3)
                .build();

        Invoice invoice = Invoice.builder()
                .id(10L)
                .branch(branch)
                .customer(customer)
                .status(InvoiceStatus.PAID)
                .totalAmount(BigDecimal.valueOf(50000))
                .details(List.of(detail))
                .build();

        when(invoiceRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(invoice));
        when(invoiceRepository.save(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));

        when(shiftService.resolveShiftForRefund(manager, 1L)).thenReturn(42L);
        when(invoiceReturnRepository.save(any(InvoiceReturn.class))).thenAnswer(inv -> inv.getArgument(0));
        when(customerRepository.findPointsById(1L)).thenReturn(20);
        when(customerRepository.deductPointsIfEnough(1L, 5)).thenReturn(1);

        Invoice refunded = invoiceService.refundInvoice(10L, "Khách đổi ý", manager);

        assertEquals(InvoiceStatus.REFUNDED, refunded.getStatus());
        assertEquals(42L, refunded.getRefundShiftSessionId());
        assertEquals(manager.getId(), refunded.getRefundedBy());
        assertNotNull(refunded.getRefundedAt());
        assertTrue(refunded.getNote().contains("Khách đổi ý"));
        verify(inventoryService).addStockAtomic(1L, 1L, 3);
        // Hóa đơn cũ chưa lưu points_earned: tính lại 50.000đ = 5 điểm và thu hồi
        verify(customerRepository).deductPointsIfEnough(1L, 5);
    }

    @Test
    @DisplayName("Ném lỗi khi hoàn trả hóa đơn đã được hoàn trả trước đó")
    void testRefundAlreadyRefunded() {
        Invoice invoice = Invoice.builder()
                .id(11L)
                .status(InvoiceStatus.REFUNDED)
                .build();

        when(invoiceRepository.findByIdForUpdate(11L)).thenReturn(Optional.of(invoice));

        assertThrows(BusinessException.class, () -> invoiceService.refundInvoice(11L, "Lỗi", manager));
    }

    @Test
    @DisplayName("Quản lý không hoàn trả được hóa đơn của chi nhánh khác chi nhánh đang đăng nhập")
    void testManagerCannotRefundOtherBranch() {
        Invoice invoice = Invoice.builder().id(12L).status(InvoiceStatus.PAID)
                .branch(Branch.builder().id(2L).build()).totalAmount(BigDecimal.TEN).build();
        when(invoiceRepository.findByIdForUpdate(12L)).thenReturn(Optional.of(invoice));

        BusinessException ex = assertThrows(BusinessException.class, () -> invoiceService.refundInvoice(12L, null, manager));
        assertEquals("BRANCH_FORBIDDEN", ex.getCode());
        verify(inventoryService, never()).addStockAtomic(anyLong(), anyLong(), anyInt());
    }

    @Test
    @DisplayName("Gửi lại cùng clientRequestId: trả hóa đơn cũ, không trừ kho lần nữa")
    void testRetryWithSameClientRequestIdReturnsExistingInvoice() {
        Invoice existing = Invoice.builder().id(55L).employeeId(cashier.getId()).clientRequestId("req-1").build();
        when(invoiceRepository.findByClientRequestId("req-1")).thenReturn(Optional.of(existing));

        InvoiceRequest req = cashRequest(null, null, null);
        req.setClientRequestId("req-1");

        assertSame(existing, invoiceService.createInvoice(req, cashier));
        verify(inventoryService, never()).deductStockAtomic(anyLong(), anyLong(), anyInt());
        verify(invoiceRepository, never()).save(any());
    }

    @Test
    @DisplayName("clientRequestId của nhân viên khác: từ chối, không trả hóa đơn của người khác")
    void testClientRequestIdOfAnotherEmployeeIsRejected() {
        Invoice existing = Invoice.builder().id(55L).employeeId(manager.getId()).clientRequestId("req-2").build();
        when(invoiceRepository.findByClientRequestId("req-2")).thenReturn(Optional.of(existing));

        InvoiceRequest req = cashRequest(null, null, null);
        req.setClientRequestId("req-2");

        BusinessException ex = assertThrows(BusinessException.class, () -> invoiceService.createInvoice(req, cashier));
        assertEquals("DUPLICATE_REQUEST", ex.getCode());
        verify(inventoryService, never()).deductStockAtomic(anyLong(), anyLong(), anyInt());
    }

    @Test
    @DisplayName("Đơn mới có clientRequestId: lưu mã vào hóa đơn")
    void testNewInvoiceStoresClientRequestId() {
        when(invoiceRepository.findByClientRequestId("req-3")).thenReturn(Optional.empty());
        when(branchRepository.findById(1L)).thenReturn(Optional.of(Branch.builder().id(1L).build()));
        when(productRepository.findById(1L)).thenReturn(Optional.of(milk()));
        when(invoiceRepository.save(any(Invoice.class))).thenAnswer(inv -> inv.getArgument(0));

        InvoiceRequest req = cashRequest(null, null, null);
        req.setClientRequestId(" req-3 ");

        Invoice saved = invoiceService.createInvoice(req, cashier);
        assertEquals("req-3", saved.getClientRequestId());
        verify(inventoryService).deductStockAtomic(1L, 1L, 2);
    }
    @Test
    @DisplayName("Danh sách hóa đơn cho quản lý: gắn tên nhân viên bán và người hoàn trả bằng một truy vấn")
    void testInvoiceListFillsStaffNames() {
        Invoice sold = Invoice.builder().id(1L).employeeId(7L).build();
        Invoice refunded = Invoice.builder().id(2L).employeeId(7L).refundedBy(8L).status(InvoiceStatus.REFUNDED).build();
        Invoice legacy = Invoice.builder().id(3L).build();
        Pageable pageable = PageRequest.of(0, 50);
        when(invoiceRepository.findByBranchIdOrderByCreatedAtDesc(1L, pageable))
                .thenReturn(new PageImpl<>(List.of(sold, refunded, legacy)));
        when(shiftService.userDisplayNames(any())).thenReturn(Map.of(7L, "Thu Ngân A", 8L, "Quản Lý B"));

        Page<Invoice> page = invoiceService.getInvoices(1L, pageable);

        assertEquals("Thu Ngân A", page.getContent().get(0).getEmployeeName());
        assertNull(page.getContent().get(0).getRefundedByName());
        assertEquals("Quản Lý B", page.getContent().get(1).getRefundedByName());
        assertNull(page.getContent().get(2).getEmployeeName());
        verify(shiftService, times(1)).userDisplayNames(any());
    }

    @Test
    @DisplayName("Thu ngân xem chi tiết hóa đơn trong ca mình: chỉ có tên người bán, không có tên người hoàn trả")
    void testCashierInvoiceDetailHidesRefunder() {
        Invoice inv = Invoice.builder().id(5L).employeeId(7L).shiftSessionId(11L).refundedBy(8L).build();
        when(invoiceRepository.findById(5L)).thenReturn(Optional.of(inv));
        when(shiftService.isOwnShift(11L, cashier)).thenReturn(true);
        when(shiftService.userDisplayName(7L)).thenReturn("Thu Ngân A");

        Invoice result = invoiceService.getInvoiceForViewer(5L, cashier);

        assertEquals("Thu Ngân A", result.getEmployeeName());
        assertNull(result.getRefundedByName());
        verify(shiftService, never()).userDisplayNames(any());
    }

    // ---------- Hoàn trả từng món ----------

    /** Hóa đơn 2 dòng: 2 x 30.000 + 1 x 40.000 = 100.000, giảm 10.000 → khách trả 90.000, được cộng 9 điểm */
    private Invoice twoLineInvoice(long id) {
        Product a = Product.builder().id(1L).name("Sữa").build();
        Product b = Product.builder().id(2L).name("Bánh").build();
        Invoice inv = Invoice.builder().id(id).branch(Branch.builder().id(1L).build())
                .customer(com.pos.customer.Customer.builder().id(5L).name("Lan").points(9).build())
                .status(InvoiceStatus.PAID).paymentMethod(PaymentMethod.CASH)
                .subtotal(BigDecimal.valueOf(100000)).discount(BigDecimal.valueOf(10000))
                .totalAmount(BigDecimal.valueOf(90000)).pointsEarned(9).pointsRedeemed(0).build();
        inv.getDetails().add(InvoiceDetail.builder().id(101L).invoice(inv).product(a).quantity(2)
                .unitPrice(BigDecimal.valueOf(30000)).totalPrice(BigDecimal.valueOf(60000)).returnedQuantity(0).build());
        inv.getDetails().add(InvoiceDetail.builder().id(102L).invoice(inv).product(b).quantity(1)
                .unitPrice(BigDecimal.valueOf(40000)).totalPrice(BigDecimal.valueOf(40000)).returnedQuantity(0).build());
        return inv;
    }

    @Test
    @DisplayName("Trả 1 món: hoàn theo tỷ lệ tiền khách thực trả, cộng kho đúng số lượng, thu hồi điểm theo tỷ lệ, trạng thái hoàn một phần")
    void partialReturnIsProportional() {
        Invoice inv = twoLineInvoice(20L);
        when(invoiceRepository.findByIdForUpdate(20L)).thenReturn(Optional.of(inv));
        when(invoiceRepository.save(any(Invoice.class))).thenAnswer(x -> x.getArgument(0));
        when(invoiceReturnRepository.save(any(InvoiceReturn.class))).thenAnswer(x -> x.getArgument(0));
        when(customerRepository.findPointsById(5L)).thenReturn(9);
        when(customerRepository.deductPointsIfEnough(5L, 2)).thenReturn(1);

        InvoiceService.ReturnResult r = invoiceService.createReturn(20L,
                List.of(new InvoiceService.ReturnLine(101L, 1)), "Hộp móp", null, manager);

        // 30.000 / 100.000 x 90.000 = 27.000; điểm thu hồi floor(9 x 27.000 / 90.000) = 2
        assertEquals(0, BigDecimal.valueOf(27000).compareTo(r.invoiceReturn().getRefundAmount()));
        assertEquals(2, r.invoiceReturn().getPointsRevoked());
        assertEquals(InvoiceStatus.PARTIALLY_REFUNDED, r.invoice().getStatus());
        assertEquals(1, inv.getDetails().get(0).getReturnedQuantity());
        assertEquals(0, BigDecimal.valueOf(63000).compareTo(r.invoice().getNetAmount()));
        verify(inventoryService).addStockAtomic(1L, 1L, 1);
        verify(customerRepository).deductPointsIfEnough(5L, 2);
    }

    @Test
    @DisplayName("Lần trả cuối hoàn nốt phần tiền và điểm còn lại, hóa đơn chuyển sang đã hoàn trả")
    void finalReturnSettlesRemainder() {
        Invoice inv = twoLineInvoice(21L);
        inv.getDetails().get(0).setReturnedQuantity(1);
        inv.setRefundedAmount(BigDecimal.valueOf(27000));
        inv.setStatus(InvoiceStatus.PARTIALLY_REFUNDED);
        when(invoiceRepository.findByIdForUpdate(21L)).thenReturn(Optional.of(inv));
        when(invoiceRepository.save(any(Invoice.class))).thenAnswer(x -> x.getArgument(0));
        when(invoiceReturnRepository.save(any(InvoiceReturn.class))).thenAnswer(x -> x.getArgument(0));
        when(invoiceReturnRepository.findByInvoiceIdOrderByCreatedAtAsc(21L)).thenReturn(List.of(
                InvoiceReturn.builder().refundAmount(BigDecimal.valueOf(27000)).pointsReturned(0).pointsRevoked(2).build()));
        when(customerRepository.findPointsById(5L)).thenReturn(7);
        when(customerRepository.deductPointsIfEnough(5L, 7)).thenReturn(1);
        when(shiftService.resolveShiftForRefund(manager, 1L)).thenReturn(42L);

        InvoiceService.ReturnResult r = invoiceService.createReturn(21L, null, null, null, manager);

        assertEquals(0, BigDecimal.valueOf(63000).compareTo(r.invoiceReturn().getRefundAmount()));
        assertEquals(7, r.invoiceReturn().getPointsRevoked());
        assertEquals(InvoiceStatus.REFUNDED, r.invoice().getStatus());
        assertEquals(42L, r.invoice().getRefundShiftSessionId());
        BigDecimal lines = r.invoiceReturn().getDetails().stream().map(InvoiceReturnDetail::getRefundAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, BigDecimal.valueOf(63000).compareTo(lines));
        verify(inventoryService).addStockAtomic(1L, 1L, 1);
        verify(inventoryService).addStockAtomic(2L, 1L, 1);
    }

    @Test
    @DisplayName("Không trả quá số lượng còn lại; thu ngân phải nhập lý do và có mã duyệt PIN đủ số tiền hoàn")
    void returnValidation() {
        Invoice inv = twoLineInvoice(22L);
        when(invoiceRepository.findByIdForUpdate(22L)).thenReturn(Optional.of(inv));

        BusinessException tooMany = assertThrows(BusinessException.class, () -> invoiceService.createReturn(22L,
                List.of(new InvoiceService.ReturnLine(102L, 2)), "x", null, manager));
        assertEquals("RETURN_QTY_EXCEEDED", tooMany.getCode());

        BusinessException noReason = assertThrows(BusinessException.class, () -> invoiceService.createReturn(22L,
                List.of(new InvoiceService.ReturnLine(102L, 1)), " ", null, cashier));
        assertEquals("RETURN_REASON_REQUIRED", noReason.getCode());

        when(approvalService.checkRefundApproval(eq("tok"), eq(cashier), eq(1L), any()))
                .thenThrow(new BusinessException("REFUND_APPROVAL_REQUIRED", "cần duyệt"));
        BusinessException noPin = assertThrows(BusinessException.class, () -> invoiceService.createReturn(22L,
                List.of(new InvoiceService.ReturnLine(102L, 1)), "Lỗi", "tok", cashier));
        assertEquals("REFUND_APPROVAL_REQUIRED", noPin.getCode());
        // 40.000 / 100.000 x 90.000 = 36.000 là số tiền cần quản lý duyệt
        verify(approvalService).checkRefundApproval("tok", cashier, 1L, BigDecimal.valueOf(36000));
        verify(inventoryService, never()).addStockAtomic(anyLong(), anyLong(), anyInt());
    }

    @Test
    @DisplayName("Quá hạn đổi trả: thu ngân bị chặn, quản lý làm được nhưng phải ghi lý do")
    void overdueReturnNeedsManagerAndReason() {
        Invoice inv = twoLineInvoice(23L);
        inv.setCreatedAt(java.time.LocalDateTime.now().minusDays(10));
        when(invoiceRepository.findByIdForUpdate(23L)).thenReturn(Optional.of(inv));

        assertEquals("RETURN_EXPIRED", assertThrows(BusinessException.class,
                () -> invoiceService.createReturn(23L, null, "Lỗi", null, cashier)).getCode());
        assertEquals("RETURN_REASON_REQUIRED", assertThrows(BusinessException.class,
                () -> invoiceService.createReturn(23L, null, null, null, manager)).getCode());
    }

    @Test
    @DisplayName("Trả hàng hư hỏng (restock=false): không cộng lại tồn kho bán và tự sinh phiếu hao hụt kiểm kê APPROVED")
    void damagedReturnSkipsRestockAndCreatesShrinkageStockCount() {
        Invoice inv = twoLineInvoice(24L);
        inv.getDetails().get(0).getProduct().setCostPrice(BigDecimal.valueOf(20000));
        when(invoiceRepository.findByIdForUpdate(24L)).thenReturn(Optional.of(inv));
        when(invoiceRepository.save(any(Invoice.class))).thenAnswer(x -> x.getArgument(0));
        when(invoiceReturnRepository.save(any(InvoiceReturn.class))).thenAnswer(x -> x.getArgument(0));
        when(stockCountRepository.save(any(StockCount.class))).thenAnswer(x -> {
            StockCount sc = x.getArgument(0);
            sc.setId(99L);
            return sc;
        });
        when(customerRepository.findPointsById(5L)).thenReturn(9);
        when(customerRepository.deductPointsIfEnough(5L, 2)).thenReturn(1);

        InvoiceService.ReturnResult r = invoiceService.createReturn(24L,
                List.of(new InvoiceService.ReturnLine(101L, 1)),
                "Vỡ nắp", null, false, AdjustmentReason.DAMAGED, manager);

        // Không cộng lại tồn kho bán
        verify(inventoryService, never()).addStockAtomic(anyLong(), anyLong(), anyInt());
        // Số lượng đã trả vẫn được ghi nhận để không trả trùng
        assertEquals(1, inv.getDetails().get(0).getReturnedQuantity());
        // Phiếu hoàn trả gắn liên kết tới phiếu hao hụt tự sinh
        assertEquals(false, r.invoiceReturn().getRestock());
        assertEquals(AdjustmentReason.DAMAGED, r.invoiceReturn().getLossReason());
        assertEquals(99L, r.invoiceReturn().getStockCountId());

        org.mockito.ArgumentCaptor<StockCount> captor = org.mockito.ArgumentCaptor.forClass(StockCount.class);
        verify(stockCountRepository).save(captor.capture());
        StockCount sc = captor.getValue();
        assertEquals(StockCountStatus.APPROVED, sc.getStatus());
        assertEquals(BigDecimal.valueOf(-20000), sc.getVarianceValue());
        assertEquals(1, sc.getLines().size());
        assertEquals(1, sc.getLines().get(0).getSystemQty());
        assertEquals(0, sc.getLines().get(0).getCountedQty());
        assertEquals(-1, sc.getLines().get(0).getDifference());
        assertEquals(AdjustmentReason.DAMAGED, sc.getLines().get(0).getReason());
    }
}
