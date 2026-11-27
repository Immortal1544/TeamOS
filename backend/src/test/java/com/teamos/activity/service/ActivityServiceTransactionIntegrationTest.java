package com.teamos.activity.service;

import com.teamos.activity.entity.ActivityEventType;
import com.teamos.activity.entity.ActivityResourceType;
import com.teamos.config.PostgreSqlTestContainerConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.IllegalTransactionStateException;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest
@Import(PostgreSqlTestContainerConfiguration.class)
class ActivityServiceTransactionIntegrationTest {

    private final ActivityService activityService;

    @Autowired
    ActivityServiceTransactionIntegrationTest(ActivityService activityService) {
        this.activityService = activityService;
    }

    @Test
    void recordingFailsWhenNoBusinessTransactionExists() {
        assertThrows(IllegalTransactionStateException.class, () ->
                activityService.recordEvent(
                        UUID.randomUUID(),
                        ActivityEventType.PROJECT_CREATED,
                        ActivityResourceType.PROJECT,
                        UUID.randomUUID(),
                        null
                )
        );
    }
}
