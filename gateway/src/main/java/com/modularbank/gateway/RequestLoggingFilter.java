package com.modularbank.gateway;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import static net.logstash.logback.argument.StructuredArguments.kv;

@Component
public class RequestLoggingFilter implements WebFilter {
    private static final Logger log = LoggerFactory.getLogger(RequestLoggingFilter.class);

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String traceId = traceId(exchange.getRequest().getHeaders().getFirst("traceparent"));
        return chain.filter(exchange).doFinally(signal -> log.info("HTTP request completed",
            kv("traceId", traceId),
            kv("httpMethod", exchange.getRequest().getMethod().name()),
            kv("path", exchange.getRequest().getPath().value()),
            kv("status", exchange.getResponse().getStatusCode() == null
                ? 0 : exchange.getResponse().getStatusCode().value())));
    }

    private String traceId(String traceParent) {
        if (traceParent == null) return "unavailable";
        String[] parts = traceParent.split("-");
        return parts.length >= 4 ? parts[1] : "unavailable";
    }
}
