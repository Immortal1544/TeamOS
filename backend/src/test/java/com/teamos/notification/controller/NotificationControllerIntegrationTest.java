package com.teamos.notification.controller;

import com.teamos.config.PostgreSqlTestContainerConfiguration;
import com.teamos.membership.entity.Membership;
import com.teamos.membership.entity.MembershipRole;
import com.teamos.membership.entity.MembershipStatus;
import com.teamos.notification.entity.Notification;
import com.teamos.notification.entity.NotificationType;
import com.teamos.organization.entity.Organization;
import com.teamos.organization.entity.OrganizationStatus;
import com.teamos.project.entity.Project;
import com.teamos.security.TeamOsPrincipal;
import com.teamos.task.entity.Task;
import com.teamos.task.entity.TaskPriority;
import com.teamos.user.entity.User;
import com.teamos.workspace.entity.Workspace;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@Import(PostgreSqlTestContainerConfiguration.class)
@Transactional
class NotificationControllerIntegrationTest {

    private final WebApplicationContext applicationContext;
    private final EntityManager entityManager;
    private MockMvc mockMvc;

    @Autowired
    NotificationControllerIntegrationTest(
            WebApplicationContext applicationContext,
            EntityManager entityManager
    ) {
        this.applicationContext = applicationContext;
        this.entityManager = entityManager;
    }

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(applicationContext)
                .apply(springSecurity())
                .build();
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void authenticatedUserSeesOnlyTheirOwnNotificationFields() throws Exception {
        TestData data = createTestData(MembershipStatus.ACTIVE, OrganizationStatus.ACTIVE);
        Instant createdAt = Instant.parse("2026-11-20T12:00:00Z");
        Instant readAt = Instant.parse("2026-11-21T12:00:00Z");
        Notification ownNotification = persistNotification(
                data.user(),
                data.organization(),
                data.task(),
                NotificationType.TASK_ASSIGNED,
                createdAt,
                readAt
        );
        persistNotification(
                data.otherUser(),
                data.organization(),
                data.task(),
                NotificationType.TASK_REASSIGNED,
                createdAt.plusSeconds(1),
                null
        );
        entityManager.flush();

        String response = mockMvc.perform(get(basePath(data.organization().getId()))
                        .session(authenticatedSession(data.user().getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(ownNotification.getId().toString()))
                .andExpect(jsonPath("$.items[0].organizationId")
                        .value(data.organization().getId().toString()))
                .andExpect(jsonPath("$.items[0].taskId").value(data.task().getId().toString()))
                .andExpect(jsonPath("$.items[0].notificationType").value("TASK_ASSIGNED"))
                .andExpect(jsonPath("$.items[0].createdAt").value(createdAt.toString()))
                .andExpect(jsonPath("$.items[0].readAt").value(readAt.toString()))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertFalse(response.contains(data.otherEmail()));
        assertFalse(response.contains("\"recipientId\""));
    }

    @Test
    void notificationFromAnotherOrganizationIsNotReturned() throws Exception {
        TestData data = createTestData(MembershipStatus.ACTIVE, OrganizationStatus.ACTIVE);
        Notification ownNotification = persistNotification(
                data.user(),
                data.organization(),
                data.task(),
                NotificationType.TASK_ASSIGNED,
                Instant.parse("2026-11-20T12:00:00Z"),
                null
        );

        Organization otherOrganization = createOrganization(
                "other-notifications-" + UUID.randomUUID(),
                OrganizationStatus.ACTIVE
        );
        entityManager.persist(otherOrganization);
        entityManager.persist(createMembership(
                data.user(),
                otherOrganization,
                MembershipRole.OWNER,
                MembershipStatus.ACTIVE
        ));
        Task otherTask = createTask(otherOrganization, "Other organization task");
        persistNotification(
                data.user(),
                otherOrganization,
                otherTask,
                NotificationType.TASK_REASSIGNED,
                Instant.parse("2026-11-22T12:00:00Z"),
                null
        );
        entityManager.flush();

        mockMvc.perform(get(basePath(data.organization().getId()))
                        .session(authenticatedSession(data.user().getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(ownNotification.getId().toString()))
                .andExpect(jsonPath("$.items[0].organizationId")
                        .value(data.organization().getId().toString()));
    }

    @Test
    void suspendedMembershipCannotReadNotifications() throws Exception {
        TestData data = createTestData(MembershipStatus.SUSPENDED, OrganizationStatus.ACTIVE);
        persistNotification(
                data.user(),
                data.organization(),
                data.task(),
                NotificationType.TASK_ASSIGNED,
                Instant.now(),
                null
        );

        mockMvc.perform(get(basePath(data.organization().getId()))
                        .session(authenticatedSession(data.user().getId())))
                .andExpect(status().isForbidden());
    }

    @Test
    void missingOrganizationMembershipCannotReadNotifications() throws Exception {
        TestData data = createTestData(MembershipStatus.ACTIVE, OrganizationStatus.ACTIVE);
        User outsider = createUser("notification-outsider-" + UUID.randomUUID() + "@example.com");
        entityManager.persist(outsider);
        entityManager.flush();

        mockMvc.perform(get(basePath(data.organization().getId()))
                        .session(authenticatedSession(outsider.getId())))
                .andExpect(status().isForbidden());
    }

    @Test
    void defaultAndMaximumPageSizesAreApplied() throws Exception {
        TestData data = createTestData(MembershipStatus.ACTIVE, OrganizationStatus.ACTIVE);
        Instant baseTime = Instant.parse("2026-11-20T12:00:00Z");
        for (int index = 0; index < 105; index++) {
            persistNotification(
                    data.user(),
                    data.organization(),
                    data.task(),
                    index % 2 == 0
                            ? NotificationType.TASK_ASSIGNED
                            : NotificationType.TASK_REASSIGNED,
                    baseTime.plusSeconds(index),
                    null
            );
        }
        entityManager.flush();
        MockHttpSession session = authenticatedSession(data.user().getId());
        String path = basePath(data.organization().getId());

        mockMvc.perform(get(path).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.items.length()").value(20))
                .andExpect(jsonPath("$.totalElements").value(105))
                .andExpect(jsonPath("$.totalPages").value(6))
                .andExpect(jsonPath("$.hasNext").value(true));

        mockMvc.perform(get(path).param("size", "100").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(100))
                .andExpect(jsonPath("$.items.length()").value(100))
                .andExpect(jsonPath("$.totalElements").value(105))
                .andExpect(jsonPath("$.hasNext").value(true));
    }

    @Test
    void invalidPaginationIsRejected() throws Exception {
        TestData data = createTestData(MembershipStatus.ACTIVE, OrganizationStatus.ACTIVE);
        MockHttpSession session = authenticatedSession(data.user().getId());
        String path = basePath(data.organization().getId());

        mockMvc.perform(get(path).param("page", "-1").session(session))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(path).param("size", "0").session(session))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(path).param("size", "101").session(session))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(path).param("size", "not-a-number").session(session))
                .andExpect(status().isBadRequest());
    }

    @Test
    void notificationOrderUsesCreatedAtThenIdDescending() throws Exception {
        TestData data = createTestData(MembershipStatus.ACTIVE, OrganizationStatus.ACTIVE);
        Instant older = Instant.parse("2026-11-20T12:00:00Z");
        Instant tied = older.plusSeconds(10);
        Instant newest = older.plusSeconds(20);
        persistNotification(
                data.user(),
                data.organization(),
                data.task(),
                NotificationType.TASK_ASSIGNED,
                older,
                null
        );
        Notification tiedOne = persistNotification(
                data.user(),
                data.organization(),
                data.task(),
                NotificationType.TASK_ASSIGNED,
                tied,
                null
        );
        Notification tiedTwo = persistNotification(
                data.user(),
                data.organization(),
                data.task(),
                NotificationType.TASK_REASSIGNED,
                tied,
                null
        );
        Notification newestNotification = persistNotification(
                data.user(),
                data.organization(),
                data.task(),
                NotificationType.TASK_ASSIGNED,
                newest,
                null
        );
        entityManager.flush();

        List<UUID> tiedIdsInDescendingOrder = entityManager.createQuery(
                        "select n.id from Notification n "
                                + "where n.recipient.id = :recipientId "
                                + "and n.organization.id = :organizationId "
                                + "and n.createdAt = :createdAt "
                                + "order by n.id desc",
                        UUID.class
                )
                .setParameter("recipientId", data.user().getId())
                .setParameter("organizationId", data.organization().getId())
                .setParameter("createdAt", tied)
                .getResultList();

        mockMvc.perform(get(basePath(data.organization().getId()))
                        .session(authenticatedSession(data.user().getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(4))
                .andExpect(jsonPath("$.items[0].id")
                        .value(newestNotification.getId().toString()))
                .andExpect(jsonPath("$.items[1].id")
                        .value(tiedIdsInDescendingOrder.get(0).toString()))
                .andExpect(jsonPath("$.items[2].id")
                        .value(tiedIdsInDescendingOrder.get(1).toString()))
                .andExpect(jsonPath("$.items[3].id")
                        .value(entityManager.createQuery(
                                        "select n.id from Notification n "
                                                + "where n.recipient.id = :recipientId "
                                                + "and n.organization.id = :organizationId "
                                                + "and n.createdAt = :createdAt",
                                        UUID.class
                                )
                                .setParameter("recipientId", data.user().getId())
                                .setParameter("organizationId", data.organization().getId())
                                .setParameter("createdAt", older)
                                .getSingleResult()
                                .toString()));

        assertTrue(tiedIdsInDescendingOrder.contains(tiedOne.getId()));
        assertTrue(tiedIdsInDescendingOrder.contains(tiedTwo.getId()));
    }

    @Test
    void emptyResultHasStandardPaginationMetadata() throws Exception {
        TestData data = createTestData(MembershipStatus.ACTIVE, OrganizationStatus.ACTIVE);

        mockMvc.perform(get(basePath(data.organization().getId()))
                        .session(authenticatedSession(data.user().getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(0))
                .andExpect(jsonPath("$.totalPages").value(0))
                .andExpect(jsonPath("$.hasNext").value(false))
                .andExpect(jsonPath("$.hasPrevious").value(false));
    }

    @Test
    void endpointRequiresAuthentication() throws Exception {
        mockMvc.perform(get(basePath(UUID.randomUUID())))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void unreadCountExcludesReadNotificationsAndOtherRecipients() throws Exception {
        TestData data = createTestData(MembershipStatus.ACTIVE, OrganizationStatus.ACTIVE);
        Instant createdAt = Instant.parse("2026-11-20T12:00:00Z");
        persistNotification(
                data.user(),
                data.organization(),
                data.task(),
                NotificationType.TASK_ASSIGNED,
                createdAt,
                null
        );
        persistNotification(
                data.user(),
                data.organization(),
                data.task(),
                NotificationType.TASK_REASSIGNED,
                createdAt.plusSeconds(1),
                null
        );
        persistNotification(
                data.user(),
                data.organization(),
                data.task(),
                NotificationType.TASK_ASSIGNED,
                createdAt.plusSeconds(2),
                createdAt.plusSeconds(3)
        );
        persistNotification(
                data.otherUser(),
                data.organization(),
                data.task(),
                NotificationType.TASK_ASSIGNED,
                createdAt.plusSeconds(4),
                null
        );
        entityManager.flush();

        mockMvc.perform(get(unreadCountPath(data.organization().getId()))
                        .session(authenticatedSession(data.user().getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadCount").value(2));
    }

    @Test
    void unreadCountIsZeroWhenUserHasNoNotifications() throws Exception {
        TestData data = createTestData(MembershipStatus.ACTIVE, OrganizationStatus.ACTIVE);

        mockMvc.perform(get(unreadCountPath(data.organization().getId()))
                        .session(authenticatedSession(data.user().getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadCount").value(0));
    }

    @Test
    void unreadCountIsZeroWhenAllUserNotificationsAreRead() throws Exception {
        TestData data = createTestData(MembershipStatus.ACTIVE, OrganizationStatus.ACTIVE);
        Instant createdAt = Instant.parse("2026-11-20T12:00:00Z");
        persistNotification(
                data.user(),
                data.organization(),
                data.task(),
                NotificationType.TASK_ASSIGNED,
                createdAt,
                createdAt.plusSeconds(1)
        );
        persistNotification(
                data.user(),
                data.organization(),
                data.task(),
                NotificationType.TASK_REASSIGNED,
                createdAt.plusSeconds(2),
                createdAt.plusSeconds(3)
        );
        entityManager.flush();

        mockMvc.perform(get(unreadCountPath(data.organization().getId()))
                        .session(authenticatedSession(data.user().getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadCount").value(0));
    }

    @Test
    void unreadCountExcludesAnotherUsersUnreadNotifications() throws Exception {
        TestData data = createTestData(MembershipStatus.ACTIVE, OrganizationStatus.ACTIVE);
        persistNotification(
                data.otherUser(),
                data.organization(),
                data.task(),
                NotificationType.TASK_ASSIGNED,
                Instant.now(),
                null
        );
        entityManager.flush();

        mockMvc.perform(get(unreadCountPath(data.organization().getId()))
                        .session(authenticatedSession(data.user().getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadCount").value(0));
    }

    @Test
    void unreadCountExcludesNotificationsFromAnotherOrganization() throws Exception {
        TestData data = createTestData(MembershipStatus.ACTIVE, OrganizationStatus.ACTIVE);
        persistNotification(
                data.user(),
                data.organization(),
                data.task(),
                NotificationType.TASK_ASSIGNED,
                Instant.parse("2026-11-20T12:00:00Z"),
                null
        );

        Organization otherOrganization = createOrganization(
                "other-unread-notifications-" + UUID.randomUUID(),
                OrganizationStatus.ACTIVE
        );
        entityManager.persist(otherOrganization);
        entityManager.persist(createMembership(
                data.user(),
                otherOrganization,
                MembershipRole.OWNER,
                MembershipStatus.ACTIVE
        ));
        Task otherTask = createTask(otherOrganization, "Other organization task");
        persistNotification(
                data.user(),
                otherOrganization,
                otherTask,
                NotificationType.TASK_REASSIGNED,
                Instant.parse("2026-11-22T12:00:00Z"),
                null
        );
        entityManager.flush();

        mockMvc.perform(get(unreadCountPath(data.organization().getId()))
                        .session(authenticatedSession(data.user().getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadCount").value(1));
    }

    @Test
    void suspendedMembershipCannotReadUnreadCount() throws Exception {
        TestData data = createTestData(MembershipStatus.SUSPENDED, OrganizationStatus.ACTIVE);

        mockMvc.perform(get(unreadCountPath(data.organization().getId()))
                        .session(authenticatedSession(data.user().getId())))
                .andExpect(status().isForbidden());
    }

    @Test
    void missingMembershipCannotReadUnreadCount() throws Exception {
        TestData data = createTestData(MembershipStatus.ACTIVE, OrganizationStatus.ACTIVE);
        User outsider = createUser("notification-count-outsider-"
                + UUID.randomUUID() + "@example.com");
        entityManager.persist(outsider);
        entityManager.flush();

        mockMvc.perform(get(unreadCountPath(data.organization().getId()))
                        .session(authenticatedSession(outsider.getId())))
                .andExpect(status().isForbidden());
    }

    @Test
    void unreadCountEndpointRequiresAuthentication() throws Exception {
        mockMvc.perform(get(unreadCountPath(UUID.randomUUID())))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void recipientMarksNotificationReadAndUnreadCountDecreases() throws Exception {
        TestData data = createTestData(MembershipStatus.ACTIVE, OrganizationStatus.ACTIVE);
        Notification notification = persistNotification(
                data.user(),
                data.organization(),
                data.task(),
                NotificationType.TASK_ASSIGNED,
                Instant.parse("2026-11-20T12:00:00Z"),
                null
        );
        entityManager.flush();
        MockHttpSession session = authenticatedSession(data.user().getId());
        String path = notificationReadPath(data.organization().getId(), notification.getId());

        mockMvc.perform(get(unreadCountPath(data.organization().getId())).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadCount").value(1));

        mockMvc.perform(patch(path).with(csrf()).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(notification.getId().toString()))
                .andExpect(jsonPath("$.organizationId")
                        .value(data.organization().getId().toString()))
                .andExpect(jsonPath("$.taskId").value(data.task().getId().toString()))
                .andExpect(jsonPath("$.notificationType").value("TASK_ASSIGNED"))
                .andExpect(jsonPath("$.createdAt").value("2026-11-20T12:00:00Z"))
                .andExpect(jsonPath("$.readAt").isNotEmpty());

        mockMvc.perform(get(unreadCountPath(data.organization().getId())).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadCount").value(0));

        entityManager.flush();
        entityManager.clear();
        Notification persistedNotification = entityManager.find(
                Notification.class,
                notification.getId()
        );
        assertNotNull(persistedNotification.getReadAt());
    }

    @Test
    void cannotMarkAnotherUsersNotificationRead() throws Exception {
        TestData data = createTestData(MembershipStatus.ACTIVE, OrganizationStatus.ACTIVE);
        Notification notification = persistNotification(
                data.otherUser(),
                data.organization(),
                data.task(),
                NotificationType.TASK_ASSIGNED,
                Instant.now(),
                null
        );
        entityManager.flush();

        mockMvc.perform(patch(notificationReadPath(
                        data.organization().getId(),
                        notification.getId()
                )).with(csrf()).session(authenticatedSession(data.user().getId())))
                .andExpect(status().isNotFound());

        entityManager.flush();
        entityManager.clear();
        assertNull(entityManager.find(Notification.class, notification.getId()).getReadAt());
    }

    @Test
    void cannotMarkNotificationFromAnotherOrganizationRead() throws Exception {
        TestData data = createTestData(MembershipStatus.ACTIVE, OrganizationStatus.ACTIVE);
        Organization otherOrganization = createOrganization(
                "other-read-notification-" + UUID.randomUUID(),
                OrganizationStatus.ACTIVE
        );
        entityManager.persist(otherOrganization);
        entityManager.persist(createMembership(
                data.user(),
                otherOrganization,
                MembershipRole.OWNER,
                MembershipStatus.ACTIVE
        ));
        Task otherTask = createTask(otherOrganization, "Other organization task");
        Notification notification = persistNotification(
                data.user(),
                otherOrganization,
                otherTask,
                NotificationType.TASK_ASSIGNED,
                Instant.now(),
                null
        );
        entityManager.flush();

        mockMvc.perform(patch(notificationReadPath(
                        data.organization().getId(),
                        notification.getId()
                )).with(csrf()).session(authenticatedSession(data.user().getId())))
                .andExpect(status().isNotFound());

        entityManager.flush();
        entityManager.clear();
        assertNull(entityManager.find(Notification.class, notification.getId()).getReadAt());
    }

    @Test
    void missingNotificationCannotBeMarkedRead() throws Exception {
        TestData data = createTestData(MembershipStatus.ACTIVE, OrganizationStatus.ACTIVE);

        mockMvc.perform(patch(notificationReadPath(
                        data.organization().getId(),
                        UUID.randomUUID()
                )).with(csrf()).session(authenticatedSession(data.user().getId())))
                .andExpect(status().isNotFound());
    }

    @Test
    void suspendedMembershipCannotMarkNotificationRead() throws Exception {
        TestData data = createTestData(MembershipStatus.SUSPENDED, OrganizationStatus.ACTIVE);
        Notification notification = persistNotification(
                data.user(),
                data.organization(),
                data.task(),
                NotificationType.TASK_ASSIGNED,
                Instant.now(),
                null
        );
        entityManager.flush();

        mockMvc.perform(patch(notificationReadPath(
                        data.organization().getId(),
                        notification.getId()
                )).with(csrf()).session(authenticatedSession(data.user().getId())))
                .andExpect(status().isForbidden());
    }

    @Test
    void missingMembershipCannotMarkNotificationRead() throws Exception {
        TestData data = createTestData(MembershipStatus.ACTIVE, OrganizationStatus.ACTIVE);
        User outsider = createUser("notification-read-outsider-"
                + UUID.randomUUID() + "@example.com");
        entityManager.persist(outsider);
        Notification notification = persistNotification(
                data.user(),
                data.organization(),
                data.task(),
                NotificationType.TASK_ASSIGNED,
                Instant.now(),
                null
        );
        entityManager.flush();

        mockMvc.perform(patch(notificationReadPath(
                        data.organization().getId(),
                        notification.getId()
                )).with(csrf()).session(authenticatedSession(outsider.getId())))
                .andExpect(status().isForbidden());
    }

    @Test
    void markingNotificationReadRequiresAuthentication() throws Exception {
        mockMvc.perform(patch(notificationReadPath(UUID.randomUUID(), UUID.randomUUID()))
                        .with(csrf()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void repeatedMarkAsReadRequestsPreserveOriginalTimestamp() throws Exception {
        TestData data = createTestData(MembershipStatus.ACTIVE, OrganizationStatus.ACTIVE);
        Notification notification = persistNotification(
                data.user(),
                data.organization(),
                data.task(),
                NotificationType.TASK_REASSIGNED,
                Instant.parse("2026-11-20T12:00:00Z"),
                null
        );
        entityManager.flush();
        MockHttpSession session = authenticatedSession(data.user().getId());
        String path = notificationReadPath(data.organization().getId(), notification.getId());

        mockMvc.perform(patch(path).with(csrf()).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.readAt").isNotEmpty());
        entityManager.flush();
        entityManager.clear();
        Instant originalReadAt = entityManager.find(
                Notification.class,
                notification.getId()
        ).getReadAt();
        assertNotNull(originalReadAt);

        mockMvc.perform(patch(path).with(csrf()).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.readAt").value(originalReadAt.toString()));
        entityManager.flush();
        entityManager.clear();
        assertEquals(originalReadAt, entityManager.find(
                Notification.class,
                notification.getId()
        ).getReadAt());
    }

    @Test
    void markAllReadUpdatesUnreadNotificationsAndReturnsExactCount() throws Exception {
        TestData data = createTestData(MembershipStatus.ACTIVE, OrganizationStatus.ACTIVE);
        Notification first = persistNotification(
                data.user(),
                data.organization(),
                data.task(),
                NotificationType.TASK_ASSIGNED,
                Instant.parse("2026-11-20T12:00:00Z"),
                null
        );
        Notification second = persistNotification(
                data.user(),
                data.organization(),
                data.task(),
                NotificationType.TASK_REASSIGNED,
                Instant.parse("2026-11-21T12:00:00Z"),
                null
        );
        Notification third = persistNotification(
                data.user(),
                data.organization(),
                data.task(),
                NotificationType.TASK_ASSIGNED,
                Instant.parse("2026-11-22T12:00:00Z"),
                null
        );
        entityManager.flush();
        UUID firstId = first.getId();
        UUID secondId = second.getId();
        UUID thirdId = third.getId();

        mockMvc.perform(patch(markAllReadPath(data.organization().getId()))
                        .with(csrf())
                        .session(authenticatedSession(data.user().getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updatedCount").value(3));

        mockMvc.perform(get(unreadCountPath(data.organization().getId()))
                        .session(authenticatedSession(data.user().getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadCount").value(0));

        assertNotNull(entityManager.find(Notification.class, firstId).getReadAt());
        assertNotNull(entityManager.find(Notification.class, secondId).getReadAt());
        assertNotNull(entityManager.find(Notification.class, thirdId).getReadAt());
    }

    @Test
    void markAllReadPreservesReadTimestampsAndIsolatesRecipientAndOrganization()
            throws Exception {
        TestData data = createTestData(MembershipStatus.ACTIVE, OrganizationStatus.ACTIVE);
        Instant originalReadAt = Instant.parse("2026-11-20T12:00:00Z");
        Notification alreadyRead = persistNotification(
                data.user(),
                data.organization(),
                data.task(),
                NotificationType.TASK_ASSIGNED,
                Instant.parse("2026-11-19T12:00:00Z"),
                originalReadAt
        );
        Notification ownUnread = persistNotification(
                data.user(),
                data.organization(),
                data.task(),
                NotificationType.TASK_REASSIGNED,
                Instant.parse("2026-11-20T12:00:00Z"),
                null
        );
        Notification anotherRecipientUnread = persistNotification(
                data.otherUser(),
                data.organization(),
                data.task(),
                NotificationType.TASK_ASSIGNED,
                Instant.parse("2026-11-21T12:00:00Z"),
                null
        );
        Organization otherOrganization = createOrganization(
                "other-mark-all-" + UUID.randomUUID(),
                OrganizationStatus.ACTIVE
        );
        entityManager.persist(otherOrganization);
        entityManager.persist(createMembership(
                data.user(),
                otherOrganization,
                MembershipRole.OWNER,
                MembershipStatus.ACTIVE
        ));
        Task otherTask = createTask(otherOrganization, "Other organization task");
        Notification anotherOrganizationUnread = persistNotification(
                data.user(),
                otherOrganization,
                otherTask,
                NotificationType.TASK_ASSIGNED,
                Instant.parse("2026-11-22T12:00:00Z"),
                null
        );
        entityManager.flush();
        UUID alreadyReadId = alreadyRead.getId();
        UUID ownUnreadId = ownUnread.getId();
        UUID anotherRecipientId = anotherRecipientUnread.getId();
        UUID anotherOrganizationId = anotherOrganizationUnread.getId();

        mockMvc.perform(patch(markAllReadPath(data.organization().getId()))
                        .with(csrf())
                        .session(authenticatedSession(data.user().getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updatedCount").value(1));

        assertEquals(originalReadAt, entityManager.find(
                Notification.class,
                alreadyReadId
        ).getReadAt());
        assertNotNull(entityManager.find(Notification.class, ownUnreadId).getReadAt());
        assertNull(entityManager.find(Notification.class, anotherRecipientId).getReadAt());
        assertNull(entityManager.find(Notification.class, anotherOrganizationId).getReadAt());
    }

    @Test
    void markAllReadReturnsZeroWhenThereAreNoUnreadNotifications() throws Exception {
        TestData data = createTestData(MembershipStatus.ACTIVE, OrganizationStatus.ACTIVE);
        persistNotification(
                data.user(),
                data.organization(),
                data.task(),
                NotificationType.TASK_ASSIGNED,
                Instant.parse("2026-11-20T12:00:00Z"),
                Instant.parse("2026-11-21T12:00:00Z")
        );
        entityManager.flush();

        mockMvc.perform(patch(markAllReadPath(data.organization().getId()))
                        .with(csrf())
                        .session(authenticatedSession(data.user().getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.updatedCount").value(0));
    }

    @Test
    void suspendedMembershipCannotMarkAllNotificationsRead() throws Exception {
        TestData data = createTestData(MembershipStatus.SUSPENDED, OrganizationStatus.ACTIVE);

        mockMvc.perform(patch(markAllReadPath(data.organization().getId()))
                        .with(csrf())
                        .session(authenticatedSession(data.user().getId())))
                .andExpect(status().isForbidden());
    }

    @Test
    void missingMembershipCannotMarkAllNotificationsRead() throws Exception {
        TestData data = createTestData(MembershipStatus.ACTIVE, OrganizationStatus.ACTIVE);
        User outsider = createUser("notification-mark-all-outsider-"
                + UUID.randomUUID() + "@example.com");
        entityManager.persist(outsider);
        entityManager.flush();

        mockMvc.perform(patch(markAllReadPath(data.organization().getId()))
                        .with(csrf())
                        .session(authenticatedSession(outsider.getId())))
                .andExpect(status().isForbidden());
    }

    @Test
    void markingAllNotificationsReadRequiresAuthentication() throws Exception {
        mockMvc.perform(patch(markAllReadPath(UUID.randomUUID())).with(csrf()))
                .andExpect(status().isUnauthorized());
    }

    private TestData createTestData(
            MembershipStatus userMembershipStatus,
            OrganizationStatus organizationStatus
    ) {
        String suffix = UUID.randomUUID().toString();
        String userEmail = "notification-user-" + suffix + "@example.com";
        String otherEmail = "notification-other-" + suffix + "@example.com";
        User user = createUser(userEmail);
        User otherUser = createUser(otherEmail);
        Organization organization = createOrganization(
                "notifications-" + suffix,
                organizationStatus
        );
        entityManager.persist(user);
        entityManager.persist(otherUser);
        entityManager.persist(organization);
        entityManager.persist(createMembership(
                user,
                organization,
                MembershipRole.OWNER,
                userMembershipStatus
        ));
        entityManager.persist(createMembership(
                otherUser,
                organization,
                MembershipRole.MEMBER,
                MembershipStatus.ACTIVE
        ));
        Task task = createTask(organization, "Notification test task");
        entityManager.flush();
        return new TestData(user, userEmail, otherUser, otherEmail, organization, task);
    }

    private Task createTask(Organization organization, String title) {
        Workspace workspace = Workspace.create(organization, "Notification test workspace");
        entityManager.persist(workspace);
        entityManager.flush();

        Project project = Project.create(workspace, "Notification test project", null);
        entityManager.persist(project);
        entityManager.flush();

        Task task = Task.create(project, title, null, TaskPriority.MEDIUM, null, 0, null);
        entityManager.persist(task);
        return task;
    }

    private Notification persistNotification(
            User recipient,
            Organization organization,
            Task task,
            NotificationType notificationType,
            Instant createdAt,
            Instant readAt
    ) {
        Notification notification = Notification.create(
                recipient,
                organization,
                task,
                notificationType
        );
        ReflectionTestUtils.setField(notification, "createdAt", createdAt);
        if (readAt != null) {
            ReflectionTestUtils.setField(notification, "readAt", readAt);
        }
        entityManager.persist(notification);
        return notification;
    }

    private User createUser(String email) {
        User user = BeanUtils.instantiateClass(User.class);
        ReflectionTestUtils.setField(user, "email", email);
        ReflectionTestUtils.setField(user, "passwordHash", "test-password-hash");
        return user;
    }

    private Organization createOrganization(String slug, OrganizationStatus status) {
        Organization organization = Organization.createActive("Notification Test Organization", slug);
        ReflectionTestUtils.setField(organization, "status", status);
        return organization;
    }

    private Membership createMembership(
            User user,
            Organization organization,
            MembershipRole role,
            MembershipStatus status
    ) {
        Membership membership = BeanUtils.instantiateClass(Membership.class);
        ReflectionTestUtils.setField(membership, "user", user);
        ReflectionTestUtils.setField(membership, "organization", organization);
        ReflectionTestUtils.setField(membership, "role", role);
        ReflectionTestUtils.setField(membership, "status", status);
        return membership;
    }

    private MockHttpSession authenticatedSession(UUID userId) {
        TeamOsPrincipal principal = new TeamOsPrincipal(userId, "session-user@example.com", null);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                principal,
                null,
                principal.getAuthorities()
        ));
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(
                HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                context
        );
        return session;
    }

    private static String basePath(UUID organizationId) {
        return "/api/v1/organizations/" + organizationId + "/notifications";
    }

    private static String unreadCountPath(UUID organizationId) {
        return basePath(organizationId) + "/unread-count";
    }

    private static String markAllReadPath(UUID organizationId) {
        return basePath(organizationId) + "/read-all";
    }

    private static String notificationReadPath(UUID organizationId, UUID notificationId) {
        return basePath(organizationId) + "/" + notificationId + "/read";
    }

    private record TestData(
            User user,
            String userEmail,
            User otherUser,
            String otherEmail,
            Organization organization,
            Task task
    ) {
    }
}
