package com.modularbank.modules.audit.infrastructure;

import com.modularbank.modules.audit.domain.AuditInboxEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface AuditInboxRepository extends JpaRepository<AuditInboxEvent, UUID> {
    boolean existsByConsumerNameAndEventId(String consumerName, UUID eventId);
}
