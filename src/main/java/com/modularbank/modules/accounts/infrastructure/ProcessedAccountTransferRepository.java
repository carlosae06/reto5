package com.modularbank.modules.accounts.infrastructure;

import com.modularbank.modules.accounts.domain.ProcessedAccountTransfer;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface ProcessedAccountTransferRepository extends JpaRepository<ProcessedAccountTransfer, UUID> {
}
