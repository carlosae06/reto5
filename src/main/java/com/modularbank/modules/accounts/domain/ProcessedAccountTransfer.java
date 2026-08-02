package com.modularbank.modules.accounts.domain;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(schema = "accounts", name = "processed_transfers")
@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ProcessedAccountTransfer {
    @Id
    @Column(name = "transfer_id")
    private UUID transferId;
    @Column(nullable = false, length = 20)
    private String result;
    @Column(length = 255)
    private String reason;
    @Column(name = "target_user_id")
    private UUID targetUserId;
    @CreationTimestamp
    @Column(name = "processed_at", nullable = false, updatable = false)
    private Instant processedAt;
}
