package com.teamos.notification.service;

import com.teamos.config.PostgreSqlTestContainerConfiguration;
import com.teamos.notification.entity.NotificationType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.IllegalTransactionStateException;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest
@Import(PostgreSqlTestContainerConfiguration.class)
class NotificationServiceTransactionIntegrationTest {

    private final NotificationService notificationService;

    @Autowired
    NotificationServiceTransactionIntegrationTest(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @Test
    void notificationCreationRequiresAnExistingTransaction() {
        assertThrows(IllegalTransactionStateException.class, () ->
                notificationService.createNotification(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        NotificationType.TASK_ASSIGNED
                )
        );
    }
}
