package com.modularbank.modules.accounts.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.modularbank.shared.observability.EventTrace;
import com.modularbank.modules.accounts.application.AccountTransferProcessor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.DltHandler;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.annotation.RetryableTopic;
import org.springframework.kafka.retrytopic.DltStrategy;
import org.springframework.retry.annotation.Backoff;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "messaging.enabled", havingValue = "true")
@Slf4j
public class TransferRequestedConsumer {
    private final AccountTransferProcessor processor;
    private final ObjectMapper objectMapper;
    private final EventTrace eventTrace;

    @RetryableTopic(attempts = "4", backoff = @Backoff(delay = 1000, multiplier = 2.0, maxDelay = 10000),
        dltStrategy = DltStrategy.FAIL_ON_ERROR, autoCreateTopics = "true")
    @KafkaListener(topics = "${topics.transfer-requested}", groupId = "monolith-accounts-v1")
    public void consume(String json) throws Exception {
        String traceParent = objectMapper.readTree(json).path("traceparent").asText(null);
        eventTrace.consume(traceParent, "consume transfer requested", () -> processor.process(json));
    }

    @DltHandler
    public void deadLetter(String json) {
        log.error("Transfer request moved to DLT: {}", json);
    }
}
