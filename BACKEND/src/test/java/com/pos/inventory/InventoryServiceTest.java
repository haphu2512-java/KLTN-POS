package com.pos.inventory;

import com.pos.branch.Branch;
import com.pos.branch.BranchRepository;
import com.pos.common.BusinessException;
import com.pos.product.Product;
import com.pos.product.ProductRepository;
import com.pos.stockcount.AdjustmentReason;
import com.pos.stockcount.StockCount;
import com.pos.stockcount.StockCountRepository;
import com.pos.stockcount.StockCountStatus;
import com.pos.user.Role;
import com.pos.user.User;
import com.pos.user.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class InventoryServiceTest {

    @Mock
    private InventoryRepository inventoryRepository;

    @Mock
    private ProductRepository productRepository;

    @Mock
    private BranchRepository branchRepository;

    @Mock
    private StockTransferRepository stockTransferRepository;

    @Mock
    private StockCountRepository stockCountRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private SimpMessagingTemplate messagingTemplate;

    @InjectMocks
    private InventoryService inventoryService;

    private final User branchAManager = User.builder().id(7L).username("mgrA").role(Role.MANAGER).currentBranchId(1L).build();
    private final User branchBManager = User.builder().id(8L).username("mgrB").role(Role.MANAGER).currentBranchId(2L).build();

    @Test
    @DisplayName("Trừ kho nguyên tử thành công và gửi thông báo WebSocket")
    void testDeductStockAtomicSuccess() {
        when(inventoryRepository.decrementStockAtomic(1L, 1L, 5)).thenReturn(1);

        assertDoesNotThrow(() -> inventoryService.deductStockAtomic(1L, 1L, 5));
        verify(inventoryRepository).decrementStockAtomic(1L, 1L, 5);
        verify(messagingTemplate).convertAndSend(eq("/topic/inventory-updates"), any(Object.class));
    }

    @Test
    @DisplayName("Ném BusinessException khi tồn kho không đủ (cập nhật thất bại = 0 rows)")
    void testDeductStockAtomicInsufficient() {
        when(inventoryRepository.decrementStockAtomic(1L, 1L, 100)).thenReturn(0);
        when(productRepository.findById(1L))
                .thenReturn(Optional.of(Product.builder().id(1L).name("Coca Cola").build()));

        BusinessException ex = assertThrows(BusinessException.class, () ->
                inventoryService.deductStockAtomic(1L, 1L, 100)
        );

        assertEquals("INSUFFICIENT_STOCK", ex.getCode());
        assertTrue(ex.getMessage().contains("Không đủ tồn kho"));
    }

    @Test
    @DisplayName("Lấy danh sách sản phẩm sắp hết hàng theo ngưỡng an toàn")
    void testGetLowStockByBranch() {
        Inventory lowStockItem = Inventory.builder()
                .id(1L)
                .quantity(3)
                .minThreshold(10)
                .build();

        when(inventoryRepository.findLowStockByBranchId(1L)).thenReturn(List.of(lowStockItem));

        List<Inventory> list = inventoryService.getLowStockByBranch(1L);
        assertNotNull(list);
        assertEquals(1, list.size());
        assertTrue(list.get(0).getQuantity() <= list.get(0).getMinThreshold());
    }

    private StockTransferRequest transferRequest(String clientRequestId, Long employeeId) {
        StockTransferRequest req = new StockTransferRequest();
        req.setFromBranchId(1L);
        req.setToBranchId(2L);
        req.setProductId(1L);
        req.setQuantity(3);
        req.setEmployeeId(employeeId);
        req.setClientRequestId(clientRequestId);
        return req;
    }

    @Test
    @DisplayName("Điều chuyển bước 1 (IN_TRANSIT): chỉ trừ kho nguồn, chưa cộng kho nhận, lưu clientRequestId")
    void testTransferStoresClientRequestId() {
        when(stockTransferRepository.findByClientRequestId("tr-1")).thenReturn(Optional.empty());
        when(inventoryRepository.decrementStockAtomic(1L, 1L, 3)).thenReturn(1);
        when(stockTransferRepository.save(any(StockTransfer.class))).thenAnswer(inv -> {
            StockTransfer t = inv.getArgument(0);
            t.setId(10L);
            return t;
        });

        StockTransfer saved = inventoryService.transferStock(transferRequest(" tr-1 ", 7L));

        assertEquals(StockTransferStatus.IN_TRANSIT, saved.getStatus());
        verify(inventoryRepository).decrementStockAtomic(1L, 1L, 3);
        verify(inventoryRepository, never()).incrementStockAtomic(anyLong(), anyLong(), anyInt());
        verify(stockTransferRepository).save(argThat(t -> "tr-1".equals(t.getClientRequestId())
                && t.getEmployeeId().equals(7L) && t.getQuantity() == 3 && t.getStatus() == StockTransferStatus.IN_TRANSIT));
    }

    @Test
    @DisplayName("Điều chuyển bước 2: chi nhánh nhận xác nhận đủ thì cộng kho nhận và đóng phiếu RECEIVED")
    void testReceiveTransferFull() {
        StockTransfer t = StockTransfer.builder()
                .id(11L).productId(1L).fromBranchId(1L).toBranchId(2L).quantity(5)
                .status(StockTransferStatus.IN_TRANSIT).build();
        when(stockTransferRepository.findByIdForUpdate(11L)).thenReturn(Optional.of(t));
        when(inventoryRepository.findByProductIdAndBranchId(1L, 2L))
                .thenReturn(Optional.of(Inventory.builder().id(9L).quantity(0).build()));
        when(stockTransferRepository.save(any(StockTransfer.class))).thenAnswer(inv -> inv.getArgument(0));

        StockTransfer received = inventoryService.receiveTransfer(11L, null, branchBManager);

        assertEquals(StockTransferStatus.RECEIVED, received.getStatus());
        assertEquals(5, received.getReceivedQuantity());
        assertEquals(8L, received.getReceivedBy());
        verify(inventoryRepository).incrementStockAtomic(1L, 2L, 5);
        verify(stockCountRepository, never()).save(any());
    }

    @Test
    @DisplayName("Điều chuyển nhận thiếu: chỉ cộng số thực nhận vào kho B, bắt buộc lý do và tự ghi hao hụt kiểm kê")
    void testReceiveTransferShortageCreatesShrinkage() {
        StockTransfer t = StockTransfer.builder()
                .id(12L).productId(1L).fromBranchId(1L).toBranchId(2L).quantity(5)
                .status(StockTransferStatus.IN_TRANSIT).build();
        when(stockTransferRepository.findByIdForUpdate(12L)).thenReturn(Optional.of(t));

        // Quản lý chi nhánh A không được nhận hộ chi nhánh B
        assertEquals("BRANCH_FORBIDDEN", assertThrows(BusinessException.class,
                () -> inventoryService.receiveTransfer(12L, new InventoryService.ReceiveTransferRequest(5, null, null), branchAManager)).getCode());

        // Thiếu hàng nhưng không chọn lý do -> từ chối
        assertEquals("ADJUST_REASON_REQUIRED", assertThrows(BusinessException.class,
                () -> inventoryService.receiveTransfer(12L, new InventoryService.ReceiveTransferRequest(3, null, null), branchBManager)).getCode());

        when(inventoryRepository.findByProductIdAndBranchId(1L, 2L))
                .thenReturn(Optional.of(Inventory.builder().id(9L).quantity(0).build()));
        when(productRepository.findById(1L))
                .thenReturn(Optional.of(Product.builder().id(1L).name("Sữa tươi").barcode("893001").costPrice(BigDecimal.valueOf(20000)).build()));
        when(stockCountRepository.save(any(StockCount.class))).thenAnswer(inv -> {
            StockCount sc = inv.getArgument(0);
            sc.setId(55L);
            return sc;
        });
        when(stockTransferRepository.save(any(StockTransfer.class))).thenAnswer(inv -> inv.getArgument(0));

        StockTransfer received = inventoryService.receiveTransfer(12L,
                new InventoryService.ReceiveTransferRequest(3, AdjustmentReason.DAMAGED, "Bể 2 hộp"), branchBManager);

        assertEquals(StockTransferStatus.RECEIVED, received.getStatus());
        assertEquals(3, received.getReceivedQuantity());
        assertEquals(AdjustmentReason.DAMAGED, received.getLossReason());
        assertEquals(55L, received.getStockCountId());
        verify(inventoryRepository).incrementStockAtomic(1L, 2L, 3);

        ArgumentCaptor<StockCount> captor = ArgumentCaptor.forClass(StockCount.class);
        verify(stockCountRepository).save(captor.capture());
        StockCount sc = captor.getValue();
        assertEquals(StockCountStatus.APPROVED, sc.getStatus());
        assertEquals(2L, sc.getBranchId());
        assertEquals(BigDecimal.valueOf(-40000), sc.getVarianceValue());
        assertEquals(-2, sc.getLines().get(0).getDifference());
        assertEquals(AdjustmentReason.DAMAGED, sc.getLines().get(0).getReason());
    }

    @Test
    @DisplayName("Hủy phiếu điều chuyển đang vận chuyển: hoàn lại tồn kho về chi nhánh xuất")
    void testCancelInTransitTransferRefundsSourceBranch() {
        StockTransfer t = StockTransfer.builder()
                .id(13L).productId(1L).fromBranchId(1L).toBranchId(2L).quantity(4)
                .status(StockTransferStatus.IN_TRANSIT).build();
        when(stockTransferRepository.findByIdForUpdate(13L)).thenReturn(Optional.of(t));

        assertEquals("BRANCH_FORBIDDEN", assertThrows(BusinessException.class,
                () -> inventoryService.cancelTransfer(13L, branchBManager)).getCode());

        when(inventoryRepository.findByProductIdAndBranchId(1L, 1L))
                .thenReturn(Optional.of(Inventory.builder().id(1L).quantity(6).build()));
        when(stockTransferRepository.save(any(StockTransfer.class))).thenAnswer(inv -> inv.getArgument(0));

        StockTransfer cancelled = inventoryService.cancelTransfer(13L, branchAManager);

        assertEquals(StockTransferStatus.CANCELLED, cancelled.getStatus());
        verify(inventoryRepository).incrementStockAtomic(1L, 1L, 4);
    }

    @Test
    @DisplayName("Gửi lại cùng clientRequestId: không trừ/cộng kho lần nữa")
    void testTransferRetryWithSameClientRequestIdIsNoOp() {
        when(stockTransferRepository.findByClientRequestId("tr-2"))
                .thenReturn(Optional.of(StockTransfer.builder().id(5L).employeeId(7L).clientRequestId("tr-2").build()));

        assertDoesNotThrow(() -> inventoryService.transferStock(transferRequest("tr-2", 7L)));

        verify(inventoryRepository, never()).decrementStockAtomic(anyLong(), anyLong(), anyInt());
        verify(inventoryRepository, never()).incrementStockAtomic(anyLong(), anyLong(), anyInt());
        verify(stockTransferRepository, never()).save(any());
    }

    @Test
    @DisplayName("clientRequestId của nhân viên khác: từ chối điều chuyển")
    void testTransferClientRequestIdOfAnotherEmployeeIsRejected() {
        when(stockTransferRepository.findByClientRequestId("tr-3"))
                .thenReturn(Optional.of(StockTransfer.builder().id(5L).employeeId(8L).clientRequestId("tr-3").build()));

        BusinessException ex = assertThrows(BusinessException.class, () ->
                inventoryService.transferStock(transferRequest("tr-3", 7L)));

        assertEquals("DUPLICATE_REQUEST", ex.getCode());
        verify(inventoryRepository, never()).decrementStockAtomic(anyLong(), anyLong(), anyInt());
    }
}
