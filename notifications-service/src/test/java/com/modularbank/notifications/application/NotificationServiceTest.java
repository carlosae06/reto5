package com.modularbank.notifications.application;

import com.modularbank.notifications.domain.NotificationType;
import com.modularbank.notifications.infrastructure.InboxEventRepository;
import com.modularbank.notifications.infrastructure.NotificationRepository;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class NotificationServiceTest {
    @Test
    void duplicateEventDoesNotCreateSecondNotification() {
        NotificationRepository notifications = mock(NotificationRepository.class);
        InboxEventRepository inbox = mock(InboxEventRepository.class);
        NotificationService service = new NotificationService(notifications, inbox);
        UUID eventId = UUID.randomUUID();
        when(inbox.existsByConsumerNameAndEventId(anyString(), eq(eventId))).thenReturn(true);

        assertThat(service.create(eventId, UUID.randomUUID(), NotificationType.TRANSFER_SENT, Map.of())).isNull();
        verifyNoInteractions(notifications);
        verify(inbox, never()).save(any());
    }
}
