package com.modularbank.notifications.infrastructure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.modularbank.notifications.application.NotificationService;
import com.modularbank.notifications.domain.NotificationType;
import com.modularbank.notifications.observability.EventTrace;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.DltHandler;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.annotation.RetryableTopic;
import org.springframework.kafka.retrytopic.DltStrategy;
import org.springframework.retry.annotation.Backoff;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static net.logstash.logback.argument.StructuredArguments.kv;

@Component
@RequiredArgsConstructor
@Slf4j
public class TransferEventsConsumer {
    private final ObjectMapper objectMapper;
    private final NotificationService notificationService;
    private final EventTrace eventTrace;

    @RetryableTopic(
        attempts = "4",
        backoff = @Backoff(delay = 1000, multiplier = 2.0, maxDelay = 10000),
        dltStrategy = DltStrategy.FAIL_ON_ERROR,
        autoCreateTopics = "true"
    )
    @KafkaListener(
        topics = {"${topics.transfer-completed}", "${topics.transfer-failed}"},
        groupId = "${spring.kafka.consumer.group-id}"
    )
    public void consume(String json) throws Exception {
        JsonNode envelope = objectMapper.readTree(json);
        String traceParent = envelope.path("traceparent").asText(null);
        eventTrace.consume(traceParent, "consume transfer result", () -> createNotification(envelope));
    }

    private void createNotification(JsonNode envelope) {
        UUID eventId = UUID.fromString(envelope.path("id").asText());
        String eventType = envelope.path("type").asText();
        JsonNode data = envelope.path("data");
        UUID userId = UUID.fromString(data.path("userId").asText());
        NotificationType notificationType = eventType.contains("failed")
            ? NotificationType.TRANSFER_FAILED
            : NotificationType.TRANSFER_SENT;
        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("transferId", data.path("transferId").asText());
        payload.put("amount", data.path("amount").asText());
        payload.put("targetAccountId", data.path("targetAccountId").asText());
        payload.put("status", data.path("status").asText());
        if (data.hasNonNull("reason")) {
            payload.put("reason", data.path("reason").asText());
        }
        notificationService.create(eventId, userId, notificationType, payload);
        String traceParent = envelope.path("traceparent").asText(null);
        log.info("Transfer notification created",
            kv("traceId", traceId(traceParent)),
            kv("transferId", data.path("transferId").asText()),
            kv("eventId", eventId));
    }

    private String traceId(String traceParent) {
        if (traceParent == null) return "unavailable";
        String[] parts = traceParent.split("-");
        return parts.length >= 4 ? parts[1] : "unavailable";
    }

    @DltHandler
    public void deadLetter(String json) {
        log.error("Transfer event moved to DLT after retries: {}", json);
    }
}
