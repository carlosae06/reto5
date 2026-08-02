package com.modularbank.modules.audit.infrastructure;

import com.modularbank.modules.audit.application.AuditEventHandler;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.*;
import org.springframework.kafka.retrytopic.DltStrategy;
import org.springframework.retry.annotation.Backoff;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "messaging.enabled", havingValue = "true")
@Slf4j
public class TransferAuditConsumer {
    private final AuditEventHandler handler;

    @RetryableTopic(attempts = "4", backoff = @Backoff(delay = 1000, multiplier = 2.0, maxDelay = 10000),
        dltStrategy = DltStrategy.FAIL_ON_ERROR, autoCreateTopics = "true")
    @KafkaListener(topics = {"${topics.transfer-completed}", "${topics.transfer-failed}"}, groupId = "monolith-audit-v1")
    public void consume(String json) throws Exception { handler.handle(json); }

    @DltHandler
    public void deadLetter(String json) { log.error("Audit event moved to DLT: {}", json); }
}
