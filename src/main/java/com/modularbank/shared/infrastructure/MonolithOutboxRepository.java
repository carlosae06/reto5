package com.modularbank.shared.infrastructure;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface MonolithOutboxRepository extends JpaRepository<MonolithOutboxEvent, UUID> {
    List<MonolithOutboxEvent> findTop100ByPublishedAtIsNullOrderByCreatedAtAsc();
}
