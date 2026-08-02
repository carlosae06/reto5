package com.modularbank.notifications.application;

import com.modularbank.notifications.domain.InboxEvent;
import com.modularbank.notifications.domain.Notification;
import com.modularbank.notifications.domain.NotificationType;
import com.modularbank.notifications.infrastructure.InboxEventRepository;
import com.modularbank.notifications.infrastructure.NotificationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class NotificationService {
    private static final String TRANSFER_CONSUMER = "notifications-transfer-events";

    private final NotificationRepository notificationRepository;
    private final InboxEventRepository inboxEventRepository;

    @Transactional(readOnly = true)
    public List<Notification> getForUser(UUID userId) {
        return notificationRepository.findByUserIdOrderByCreatedAtDesc(userId);
    }

    @Transactional
    public Notification create(UUID eventId, UUID userId, NotificationType type, Map<String, String> payload) {
        if (eventId != null && inboxEventRepository.existsByConsumerNameAndEventId(TRANSFER_CONSUMER, eventId)) {
            return null;
        }
        Notification saved = notificationRepository.save(Notification.builder()
            .eventId(eventId)
            .userId(userId)
            .type(type)
            .payload(payload == null ? Map.of() : payload)
            .build());
        if (eventId != null) {
            inboxEventRepository.save(InboxEvent.builder()
                .consumerName(TRANSFER_CONSUMER)
                .eventId(eventId)
                .build());
        }
        return saved;
    }
}
