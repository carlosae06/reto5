package com.modularbank.shared.infrastructure;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(schema = "accounts", name = "outbox_events")
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MonolithOutboxEvent {
    @Id
    private UUID id;
    @Column(nullable = false, length = 200)
    private String topic;
    @Column(name = "aggregate_key", nullable = false, length = 100)
    private String aggregateKey;
    @Column(nullable = false, columnDefinition = "text")
    private String payload;
    @Column(name = "trace_parent", length = 100)
    private String traceParent;
    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
    @Column(name = "published_at")
    private Instant publishedAt;
    @Column(nullable = false)
    @Builder.Default
    private int attempts = 0;
}
