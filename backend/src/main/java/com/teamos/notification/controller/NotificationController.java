package com.teamos.notification.controller;

import com.teamos.notification.dto.NotificationPageResponse;
import com.teamos.notification.dto.NotificationMarkAllReadResponse;
import com.teamos.notification.dto.NotificationResponse;
import com.teamos.notification.dto.NotificationUnreadCountResponse;
import com.teamos.notification.service.NotificationService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/organizations/{organizationId}/notifications")
public class NotificationController {

    private final NotificationService notificationService;

    public NotificationController(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @GetMapping
    public NotificationPageResponse findCurrentUserNotifications(
            @PathVariable UUID organizationId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "" + NotificationService.DEFAULT_PAGE_SIZE) int size
    ) {
        return notificationService.findCurrentUserNotifications(organizationId, page, size);
    }

    @GetMapping("/unread-count")
    public NotificationUnreadCountResponse countCurrentUserUnreadNotifications(
            @PathVariable UUID organizationId
    ) {
        return notificationService.countCurrentUserUnreadNotifications(organizationId);
    }

    @PatchMapping("/read-all")
    public NotificationMarkAllReadResponse markAllCurrentUserNotificationsAsRead(
            @PathVariable UUID organizationId
    ) {
        return notificationService.markAllCurrentUserNotificationsAsRead(organizationId);
    }

    @PatchMapping("/{notificationId}/read")
    public NotificationResponse markCurrentUserNotificationAsRead(
            @PathVariable UUID organizationId,
            @PathVariable UUID notificationId
    ) {
        return notificationService.markCurrentUserNotificationAsRead(
                organizationId,
                notificationId
        );
    }
}
