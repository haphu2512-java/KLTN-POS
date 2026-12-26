package com.pos.inventory;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface StockTransferRepository extends JpaRepository<StockTransfer, Long> {
    Optional<StockTransfer> findByClientRequestId(String clientRequestId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM StockTransfer t WHERE t.id = :id")
    Optional<StockTransfer> findByIdForUpdate(@Param("id") Long id);

    @Query("SELECT t FROM StockTransfer t "
            + "WHERE (:branchId IS NULL OR t.fromBranchId = :branchId OR t.toBranchId = :branchId) "
            + "ORDER BY CASE WHEN t.status = com.pos.inventory.StockTransferStatus.IN_TRANSIT THEN 0 ELSE 1 END, "
            + "t.createdAt DESC")
    List<StockTransfer> findRecent(@Param("branchId") Long branchId, Pageable pageable);
}
