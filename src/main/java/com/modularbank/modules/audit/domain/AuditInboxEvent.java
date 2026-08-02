package com.modularbank.modules.audit.domain;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(schema = "audit", name = "inbox_events", uniqueConstraints =
    @UniqueConstraint(columnNames = {"consumer_name", "event_id"}))
@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class AuditInboxEvent {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @Column(name = "consumer_name", nullable = false, length = 100)
    private String consumerName;
    @Column(name = "event_id", nullable = false)
    private UUID eventId;
    @CreationTimestamp
    @Column(name = "processed_at", nullable = false, updatable = false)
    private Instant processedAt;
}
