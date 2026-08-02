package com.modularbank.notifications.api;

import com.modularbank.notifications.application.NotificationService;
import com.modularbank.notifications.domain.Notification;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class NotificationsController {
    private final NotificationService notificationService;

    @Value("${internal.service-key}")
    private String serviceKey;

    @GetMapping("/notifications")
    public List<Notification> getNotifications(Authentication authentication) {
        return notificationService.getForUser((UUID) authentication.getPrincipal());
    }

    @PostMapping("/internal/notifications")
    @ResponseStatus(HttpStatus.CREATED)
    public Notification createInternal(
            @RequestHeader("X-Service-Key") String providedKey,
            @RequestBody @Valid InternalNotificationRequest request) {
        if (!constantTimeEquals(serviceKey, providedKey)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid service credential");
        }
        return notificationService.create(request.eventId(), request.userId(), request.type(), request.payload());
    }

    private boolean constantTimeEquals(String expected, String actual) {
        return java.security.MessageDigest.isEqual(
            expected.getBytes(java.nio.charset.StandardCharsets.UTF_8),
            actual.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
