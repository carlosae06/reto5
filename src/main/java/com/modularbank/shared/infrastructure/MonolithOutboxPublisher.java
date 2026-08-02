package com.modularbank.shared.infrastructure;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.TimeUnit;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "messaging.enabled", havingValue = "true")
@Slf4j
public class MonolithOutboxPublisher {
    private final MonolithOutboxRepository repository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final OpenTelemetry openTelemetry;

    @Scheduled(fixedDelayString = "${outbox.poll-delay-ms:500}")
    @Transactional
    public void publishPending() {
        for (MonolithOutboxEvent event : repository.findTop100ByPublishedAtIsNullOrderByCreatedAtAsc()) {
            try {
                io.opentelemetry.api.trace.Span span = continuedSpan(event.getTraceParent(), event.getTopic());
                try (Scope ignored = span.makeCurrent()) {
                    ProducerRecord<String, String> record = new ProducerRecord<>(
                        event.getTopic(), event.getAggregateKey(), event.getPayload());
                    if (event.getTraceParent() != null) {
                        record.headers().add("traceparent", event.getTraceParent().getBytes(StandardCharsets.UTF_8));
                    }
                    record.headers().add("event-id", event.getId().toString().getBytes(StandardCharsets.UTF_8));
                    kafkaTemplate.send(record).get(10, TimeUnit.SECONDS);
                    event.setPublishedAt(Instant.now());
                } catch (Exception ex) {
                    span.recordException(ex);
                    span.setStatus(StatusCode.ERROR, ex.getMessage() == null ? "Outbox publish failed" : ex.getMessage());
                    throw ex;
                } finally {
                    span.end();
                }
            } catch (Exception ex) {
                event.setAttempts(event.getAttempts() + 1);
                log.warn("Monolith outbox publish failed eventId={}", event.getId(), ex);
            }
            repository.save(event);
        }
    }

    private io.opentelemetry.api.trace.Span continuedSpan(String traceParent, String topic) {
        var builder = openTelemetry.getTracer("finbank-outbox")
            .spanBuilder("outbox publish " + topic).setSpanKind(SpanKind.PRODUCER);
        if (traceParent != null) {
            String[] parts = traceParent.split("-");
            if (parts.length == 4 && parts[1].length() == 32 && parts[2].length() == 16) {
                TraceFlags flags = (Integer.parseInt(parts[3], 16) & 1) == 1
                    ? TraceFlags.getSampled() : TraceFlags.getDefault();
                SpanContext parent = SpanContext.createFromRemoteParent(
                    parts[1], parts[2], flags, TraceState.getDefault());
                return builder.setParent(Context.root().with(io.opentelemetry.api.trace.Span.wrap(parent))).startSpan();
            }
        }
        return builder.setNoParent().startSpan();
    }
}
