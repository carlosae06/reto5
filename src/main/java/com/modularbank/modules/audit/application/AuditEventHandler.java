package com.modularbank.modules.audit.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.modularbank.modules.audit.domain.AuditInboxEvent;
import com.modularbank.modules.audit.infrastructure.AuditInboxRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AuditEventHandler {
    private static final String CONSUMER = "audit-transfer-events";
    private final AuditService auditService;
    private final AuditInboxRepository inboxRepository;
    private final ObjectMapper objectMapper;

    @Transactional
    public void handle(String json) throws Exception {
        JsonNode envelope = objectMapper.readTree(json);
        UUID eventId = UUID.fromString(envelope.path("id").asText());
        if (inboxRepository.existsByConsumerNameAndEventId(CONSUMER, eventId)) return;
        JsonNode data = envelope.path("data");
        UUID userId = UUID.fromString(data.path("userId").asText());
        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put("eventId", eventId.toString());
        metadata.put("transferId", data.path("transferId").asText());
        metadata.put("amount", data.path("amount").asText());
        metadata.put("status", data.path("status").asText());
        if (data.hasNonNull("reason")) metadata.put("reason", data.path("reason").asText());
        String action = envelope.path("type").asText().contains("completed")
            ? "TRANSFER_EXECUTED" : "TRANSFER_FAILED";
        auditService.record(userId, action, metadata);
        inboxRepository.save(AuditInboxEvent.builder().consumerName(CONSUMER).eventId(eventId).build());
    }
}
