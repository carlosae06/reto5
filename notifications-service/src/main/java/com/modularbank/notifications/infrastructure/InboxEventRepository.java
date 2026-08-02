package com.modularbank.notifications.infrastructure;

import com.modularbank.notifications.domain.InboxEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface InboxEventRepository extends JpaRepository<InboxEvent, UUID> {
    boolean existsByConsumerNameAndEventId(String consumerName, UUID eventId);
}
