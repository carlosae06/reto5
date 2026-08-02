package com.modularbank.transfers.infrastructure;

import com.modularbank.transfers.domain.Transfer;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.UUID;

public interface TransferRepository extends JpaRepository<Transfer, UUID> {
    @Query("""
        select t from Transfer t
        where (t.sourceAccountId = :accountId or t.targetAccountId = :accountId)
          and (t.userId = :userId or t.targetUserId = :userId)
        order by t.createdAt desc
        """)
    List<Transfer> findHistory(UUID accountId, UUID userId);
}
