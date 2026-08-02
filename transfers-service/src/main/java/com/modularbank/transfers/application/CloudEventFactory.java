package com.modularbank.transfers.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class CloudEventFactory {
    private final ObjectMapper objectMapper;

    public EventEnvelope create(String type, UUID transferId, UUID causationId,
                                String traceParent, Map<String, Object> data) {
        UUID eventId = UUID.randomUUID();
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("specversion", "1.0");
        envelope.put("id", eventId.toString());
        envelope.put("source", "/finbank/transfers-service");
        envelope.put("type", type);
        envelope.put("subject", "transfer/" + transferId);
        envelope.put("time", Instant.now().toString());
        envelope.put("datacontenttype", "application/json");
        envelope.put("dataschema", "schemas/" + type.substring("com.finbank.".length()).replace('.', '-') + ".json");
        envelope.put("correlationid", transferId.toString());
        if (causationId != null) envelope.put("causationid", causationId.toString());
        if (traceParent != null && !traceParent.isBlank()) envelope.put("traceparent", traceParent);
        envelope.put("data", data);
        try {
            return new EventEnvelope(eventId, objectMapper.writeValueAsString(envelope));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize event", e);
        }
    }

    public record EventEnvelope(UUID id, String json) {}
}
