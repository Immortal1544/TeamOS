package com.teamos.notification.websocket;

import com.teamos.notification.dto.NotificationCreatedMessage;
import com.teamos.notification.event.NotificationCreatedEvent;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
public class NotificationCreatedWebSocketListener {

    private static final String DESTINATION_TEMPLATE =
            "/topic/organizations/%s/users/%s/notifications";

    private final SimpMessagingTemplate messagingTemplate;

    public NotificationCreatedWebSocketListener(SimpMessagingTemplate messagingTemplate) {
        this.messagingTemplate = messagingTemplate;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void sendAfterCommit(NotificationCreatedEvent event) {
        String destination = DESTINATION_TEMPLATE.formatted(
                event.organizationId(),
                event.recipientId()
        );
        messagingTemplate.convertAndSend(
                destination,
                new NotificationCreatedMessage(event.notificationId())
        );
    }
}
