package com.modularbank.transfers.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.modularbank.transfers.application.dto.TransferRequest;
import com.modularbank.transfers.domain.*;
import com.modularbank.transfers.infrastructure.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static net.logstash.logback.argument.StructuredArguments.kv;

@Service
@RequiredArgsConstructor
@Slf4j
public class TransferService {
    private static final String ACCOUNT_RESULT_CONSUMER = "transfers-account-results";

    private final TransferRepository transferRepository;
    private final IdempotencyRepository idempotencyRepository;
    private final InboxEventRepository inboxEventRepository;
    private final OutboxEventRepository outboxEventRepository;
    private final CloudEventFactory eventFactory;
    private final ObjectMapper objectMapper;

    @Value("${topics.transfer-requested}") private String transferRequestedTopic;
    @Value("${topics.transfer-completed}") private String transferCompletedTopic;
    @Value("${topics.transfer-failed}") private String transferFailedTopic;

    @Transactional
    public Transfer create(UUID userId, TransferRequest request, String idempotencyKey, String traceParent) {
        if (request.sourceAccountId().equals(request.targetAccountId())) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                "Source and target accounts must be different");
        }
        String effectiveKey = idempotencyKey == null || idempotencyKey.isBlank()
            ? UUID.randomUUID().toString() : idempotencyKey.trim();
        if (effectiveKey.length() > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Idempotency-Key is too long");
        }
        String requestHash = hash(userId + "|" + request.sourceAccountId() + "|" + request.targetAccountId()
            + "|" + request.amount().stripTrailingZeros().toPlainString() + "|" + request.reference());
        var existing = idempotencyRepository.findByUserIdAndIdempotencyKey(userId, effectiveKey);
        if (existing.isPresent()) {
            if (!existing.get().getRequestHash().equals(requestHash)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Idempotency-Key was already used with a different request");
            }
            return transferRepository.findById(existing.get().getTransferId()).orElseThrow();
        }

        Transfer transfer = transferRepository.save(Transfer.builder()
            .userId(userId)
            .sourceAccountId(request.sourceAccountId())
            .targetAccountId(request.targetAccountId())
            .amount(request.amount())
            .reference(request.reference())
            .status(TransferStatus.PENDING)
            .build());
        idempotencyRepository.save(IdempotencyRecord.builder()
            .userId(userId).idempotencyKey(effectiveKey).requestHash(requestHash).transferId(transfer.getId()).build());

        Map<String, Object> data = Map.of(
            "transferId", transfer.getId().toString(),
            "userId", userId.toString(),
            "sourceAccountId", request.sourceAccountId().toString(),
            "targetAccountId", request.targetAccountId().toString(),
            "amount", request.amount().toPlainString(),
            "reference", request.reference() == null ? "" : request.reference()
        );
        var event = eventFactory.create("com.finbank.transfer.requested.v1", transfer.getId(), null, traceParent, data);
        saveOutbox(event.id(), transferRequestedTopic, transfer.getId(), event.json(), traceParent);
        log.info("Transfer request accepted",
            kv("traceId", traceId(traceParent)),
            kv("transferId", transfer.getId()),
            kv("status", transfer.getStatus()));
        return transfer;
    }

    @Transactional
    public void applyAccountResult(String json) throws Exception {
        JsonNode envelope = objectMapper.readTree(json);
        UUID eventId = UUID.fromString(envelope.path("id").asText());
        if (inboxEventRepository.existsByConsumerNameAndEventId(ACCOUNT_RESULT_CONSUMER, eventId)) return;
        JsonNode data = envelope.path("data");
        UUID transferId = UUID.fromString(data.path("transferId").asText());
        Transfer transfer = transferRepository.findById(transferId)
            .orElseThrow(() -> new IllegalStateException("Transfer not found: " + transferId));
        if (transfer.getStatus() != TransferStatus.PENDING) {
            inboxEventRepository.save(inbox(eventId));
            return;
        }
        boolean completed = envelope.path("type").asText().contains("completed");
        transfer.setStatus(completed ? TransferStatus.COMPLETED : TransferStatus.FAILED);
        transfer.setCompletedAt(Instant.now());
        if (data.hasNonNull("targetUserId")) transfer.setTargetUserId(UUID.fromString(data.path("targetUserId").asText()));
        if (!completed) transfer.setFailureReason(data.path("reason").asText("TRANSFER_REJECTED"));
        transferRepository.save(transfer);

        Map<String, Object> finalData = new java.util.LinkedHashMap<>();
        finalData.put("transferId", transferId.toString());
        finalData.put("userId", transfer.getUserId().toString());
        finalData.put("sourceAccountId", transfer.getSourceAccountId().toString());
        finalData.put("targetAccountId", transfer.getTargetAccountId().toString());
        finalData.put("amount", transfer.getAmount().toPlainString());
        finalData.put("status", transfer.getStatus().name());
        if (!completed) finalData.put("reason", transfer.getFailureReason());
        String finalType = completed ? "com.finbank.transfer.completed.v1" : "com.finbank.transfer.failed.v1";
        String topic = completed ? transferCompletedTopic : transferFailedTopic;
        String traceParent = envelope.path("traceparent").asText(null);
        var finalEvent = eventFactory.create(finalType, transferId, eventId, traceParent, finalData);
        saveOutbox(finalEvent.id(), topic, transferId, finalEvent.json(), traceParent);
        inboxEventRepository.save(inbox(eventId));
        log.info("Transfer result applied",
            kv("traceId", traceId(traceParent)),
            kv("transferId", transferId),
            kv("status", transfer.getStatus()));
    }

    @Transactional(readOnly = true)
    public Transfer get(UUID id, UUID userId) {
        Transfer transfer = transferRepository.findById(id)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Transfer not found"));
        if (!transfer.getUserId().equals(userId) && !userId.equals(transfer.getTargetUserId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied");
        }
        return transfer;
    }

    @Transactional(readOnly = true)
    public List<Transfer> history(UUID accountId, UUID userId) {
        return transferRepository.findHistory(accountId, userId);
    }

    public Transfer awaitFinal(UUID id, UUID userId, Duration timeout) {
        Instant deadline = Instant.now().plus(timeout);
        Transfer current;
        do {
            current = get(id, userId);
            if (current.getStatus() != TransferStatus.PENDING) return current;
            try { Thread.sleep(100); } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return current;
            }
        } while (Instant.now().isBefore(deadline));
        return current;
    }

    private InboxEvent inbox(UUID eventId) {
        return InboxEvent.builder().consumerName(ACCOUNT_RESULT_CONSUMER).eventId(eventId).build();
    }

    private void saveOutbox(UUID eventId, String topic, UUID aggregateId, String payload, String traceParent) {
        outboxEventRepository.save(OutboxEvent.builder().id(eventId).topic(topic)
            .aggregateKey(aggregateId.toString()).payload(payload).traceParent(traceParent).build());
    }

    private String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String traceId(String traceParent) {
        if (traceParent == null) return "unavailable";
        String[] parts = traceParent.split("-");
        return parts.length >= 4 ? parts[1] : "unavailable";
    }
}
