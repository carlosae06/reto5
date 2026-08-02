package com.modularbank.modules.accounts.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.modularbank.modules.accounts.domain.Account;
import com.modularbank.modules.accounts.domain.ProcessedAccountTransfer;
import com.modularbank.modules.accounts.infrastructure.AccountRepository;
import com.modularbank.modules.accounts.infrastructure.ProcessedAccountTransferRepository;
import com.modularbank.shared.infrastructure.MonolithOutboxEvent;
import com.modularbank.shared.infrastructure.MonolithOutboxRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

import static net.logstash.logback.argument.StructuredArguments.kv;

@Service
@RequiredArgsConstructor
@Slf4j
public class AccountTransferProcessor {
    private final AccountRepository accountRepository;
    private final ProcessedAccountTransferRepository processedRepository;
    private final MonolithOutboxRepository outboxRepository;
    private final ObjectMapper objectMapper;

    @Value("${topics.account-completed}") private String completedTopic;
    @Value("${topics.account-rejected}") private String rejectedTopic;

    @Transactional
    public void process(String json) throws Exception {
        JsonNode envelope = objectMapper.readTree(json);
        JsonNode data = envelope.path("data");
        UUID transferId = UUID.fromString(data.path("transferId").asText());
        if (processedRepository.existsById(transferId)) return;

        UUID userId = UUID.fromString(data.path("userId").asText());
        UUID sourceId = UUID.fromString(data.path("sourceAccountId").asText());
        UUID targetId = UUID.fromString(data.path("targetAccountId").asText());
        BigDecimal amount = new BigDecimal(data.path("amount").asText());
        List<Account> locked = accountRepository.findAllByIdForUpdate(List.of(sourceId, targetId));
        Account source = locked.stream().filter(a -> a.getId().equals(sourceId)).findFirst().orElse(null);
        Account target = locked.stream().filter(a -> a.getId().equals(targetId)).findFirst().orElse(null);

        boolean completed = true;
        String reason = null;
        if (source == null || target == null) {
            completed = false; reason = "ACCOUNT_NOT_FOUND";
        } else if (!source.getUserId().equals(userId)) {
            completed = false; reason = "SOURCE_ACCOUNT_FORBIDDEN";
        } else if (amount.compareTo(BigDecimal.ZERO) <= 0) {
            completed = false; reason = "INVALID_AMOUNT";
        } else if (source.getBalance().compareTo(amount) < 0) {
            completed = false; reason = "INSUFFICIENT_FUNDS";
        }

        UUID targetUserId = target == null ? null : target.getUserId();
        if (completed) {
            source.setBalance(source.getBalance().subtract(amount));
            target.setBalance(target.getBalance().add(amount));
            accountRepository.saveAll(List.of(source, target));
        }
        processedRepository.save(ProcessedAccountTransfer.builder()
            .transferId(transferId).result(completed ? "COMPLETED" : "REJECTED")
            .reason(reason).targetUserId(targetUserId).build());

        UUID eventId = UUID.randomUUID();
        String type = completed ? "com.finbank.account.transfer-completed.v1"
            : "com.finbank.account.transfer-rejected.v1";
        Map<String, Object> resultData = new LinkedHashMap<>();
        resultData.put("transferId", transferId.toString());
        resultData.put("status", completed ? "COMPLETED" : "REJECTED");
        if (targetUserId != null) resultData.put("targetUserId", targetUserId.toString());
        if (reason != null) resultData.put("reason", reason);
        Map<String, Object> resultEvent = new LinkedHashMap<>();
        resultEvent.put("specversion", "1.0");
        resultEvent.put("id", eventId.toString());
        resultEvent.put("source", "/finbank/monolith/accounts");
        resultEvent.put("type", type);
        resultEvent.put("subject", "transfer/" + transferId);
        resultEvent.put("time", Instant.now().toString());
        resultEvent.put("datacontenttype", "application/json");
        resultEvent.put("correlationid", transferId.toString());
        resultEvent.put("causationid", envelope.path("id").asText());
        String traceParent = envelope.path("traceparent").asText(null);
        if (traceParent != null) resultEvent.put("traceparent", traceParent);
        resultEvent.put("data", resultData);
        outboxRepository.save(MonolithOutboxEvent.builder()
            .id(eventId).topic(completed ? completedTopic : rejectedTopic)
            .aggregateKey(transferId.toString()).payload(objectMapper.writeValueAsString(resultEvent))
            .traceParent(traceParent).build());
        log.info("Account transfer processed",
            kv("traceId", traceId(traceParent)),
            kv("transferId", transferId),
            kv("result", completed ? "COMPLETED" : "REJECTED"));
    }

    private String traceId(String traceParent) {
        if (traceParent == null) return "unavailable";
        String[] parts = traceParent.split("-");
        return parts.length >= 4 ? parts[1] : "unavailable";
    }
}
