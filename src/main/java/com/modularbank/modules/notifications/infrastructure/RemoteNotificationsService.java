package com.modularbank.modules.notifications.infrastructure;

import com.modularbank.modules.notifications.application.NotificationsService;
import com.modularbank.modules.notifications.domain.Notification;
import com.modularbank.modules.notifications.domain.NotificationType;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "notifications.mode", havingValue = "remote")
public class RemoteNotificationsService implements NotificationsService {
    private final RestClient.Builder restClientBuilder;

    @Value("${notifications.service-url}")
    private String serviceUrl;

    @Value("${notifications.service-key}")
    private String serviceKey;

    @Override
    public void send(UUID userId, NotificationType type, Map<String, String> payload) {
        restClientBuilder.baseUrl(serviceUrl).build().post()
            .uri("/internal/notifications")
            .header("X-Service-Key", serviceKey)
            .body(new InternalNotificationRequest(null, userId, type, payload))
            .retrieve()
            .toBodilessEntity();
    }

    @Override
    public List<Notification> getForUser(UUID userId) {
        throw new UnsupportedOperationException("Notification reads are routed by the Gateway");
    }

    private record InternalNotificationRequest(
        UUID eventId, UUID userId, NotificationType type, Map<String, String> payload) {}
}
