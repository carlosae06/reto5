package com.modularbank.transfers.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.modularbank.transfers.application.TransferService;
import com.modularbank.transfers.observability.EventTrace;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.DltHandler;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.annotation.RetryableTopic;
import org.springframework.kafka.retrytopic.DltStrategy;
import org.springframework.retry.annotation.Backoff;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class AccountResultConsumer {
    private final TransferService transferService;
    private final ObjectMapper objectMapper;
    private final EventTrace eventTrace;

    @RetryableTopic(attempts = "4", backoff = @Backoff(delay = 1000, multiplier = 2.0, maxDelay = 10000),
        dltStrategy = DltStrategy.FAIL_ON_ERROR, autoCreateTopics = "true")
    @KafkaListener(topics = {"${topics.account-completed}", "${topics.account-rejected}"},
        groupId = "${spring.kafka.consumer.group-id}")
    public void consume(String json) throws Exception {
        String traceParent = objectMapper.readTree(json).path("traceparent").asText(null);
        eventTrace.consume(traceParent, "consume account result", () -> transferService.applyAccountResult(json));
    }

    @DltHandler
    public void deadLetter(String json) {
        log.error("Account result moved to DLT: {}", json);
    }
}
