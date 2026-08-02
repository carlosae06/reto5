package com.modularbank.notifications.api;

import com.modularbank.notifications.domain.NotificationType;
import jakarta.validation.constraints.NotNull;

import java.util.Map;
import java.util.UUID;

public record InternalNotificationRequest(
    UUID eventId,
    @NotNull UUID userId,
    @NotNull NotificationType type,
    Map<String, String> payload
) {}
