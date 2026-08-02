package com.modularbank.notifications.observability;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.SpanKind;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.Scope;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class EventTrace {
    private final OpenTelemetry openTelemetry;

    public void consume(String traceParent, String spanName, CheckedRunnable action) throws Exception {
        Span span = createSpan(traceParent, spanName);
        try (Scope ignored = span.makeCurrent()) {
            action.run();
        } catch (Exception ex) {
            span.recordException(ex);
            span.setStatus(StatusCode.ERROR, ex.getMessage() == null ? "Event processing failed" : ex.getMessage());
            throw ex;
        } finally {
            span.end();
        }
    }

    private Span createSpan(String traceParent, String spanName) {
        var builder = openTelemetry.getTracer("finbank-events").spanBuilder(spanName)
            .setSpanKind(SpanKind.CONSUMER).setAttribute("messaging.system", "kafka");
        if (traceParent != null) {
            String[] parts = traceParent.split("-");
            if (parts.length == 4 && parts[1].length() == 32 && parts[2].length() == 16) {
                try {
                    TraceFlags flags = (Integer.parseInt(parts[3], 16) & 1) == 1
                        ? TraceFlags.getSampled() : TraceFlags.getDefault();
                    SpanContext parent = SpanContext.createFromRemoteParent(
                        parts[1], parts[2], flags, TraceState.getDefault());
                    if (parent.isValid()) {
                        return builder.setParent(Context.root().with(Span.wrap(parent))).startSpan();
                    }
                } catch (NumberFormatException ignored) {
                    // Invalid external trace context starts a new trace.
                }
            }
        }
        return builder.setNoParent().startSpan();
    }

    @FunctionalInterface
    public interface CheckedRunnable {
        void run() throws Exception;
    }
}
