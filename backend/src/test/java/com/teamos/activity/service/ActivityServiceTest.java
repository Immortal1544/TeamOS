package com.teamos.activity.service;

import com.teamos.activity.dto.ActivityPageResponse;
import com.teamos.activity.entity.ActivityEvent;
import com.teamos.activity.entity.ActivityEventType;
import com.teamos.activity.entity.ActivityMetadata;
import com.teamos.activity.entity.ActivityResourceType;
import com.teamos.activity.exception.InvalidActivityPaginationException;
import com.teamos.activity.repository.ActivityEventRepository;
import com.teamos.membership.entity.Membership;
import com.teamos.membership.service.MembershipAuthorizationService;
import com.teamos.membership.service.OrganizationPermission;
import com.teamos.organization.entity.Organization;
import com.teamos.security.CurrentUserProvider;
import com.teamos.user.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ActivityServiceTest {

    @Mock
    private ActivityEventRepository activityEventRepository;

    @Mock
    private MembershipAuthorizationService authorizationService;

    @Mock
    private CurrentUserProvider currentUserProvider;

    @InjectMocks
    private ActivityService activityService;

    private UUID organizationId;
    private UUID actorId;
    private Membership membership;
    private User actor;
    private Organization organization;

    @BeforeEach
    void setUp() {
        organizationId = UUID.randomUUID();
        actorId = UUID.randomUUID();
        membership = org.mockito.Mockito.mock(Membership.class);
        actor = org.mockito.Mockito.mock(User.class);
        organization = org.mockito.Mockito.mock(Organization.class);
    }

    @Test
    void recordingUsesTheAuthenticatedActorAndAuthorizedOrganization() {
        prepareAuthorization();
        when(currentUserProvider.getCurrentUserId()).thenReturn(actorId);
        UUID resourceId = UUID.randomUUID();
        activityService.recordEvent(
                organizationId,
                ActivityEventType.PROJECT_UPDATED,
                ActivityResourceType.PROJECT,
                resourceId,
                ActivityMetadata.changedFields(List.of("name"))
        );

        ArgumentCaptor<ActivityEvent> eventCaptor = ArgumentCaptor.forClass(ActivityEvent.class);
        verify(activityEventRepository).save(eventCaptor.capture());
        ActivityEvent event = eventCaptor.getValue();
        assertEquals(actorId, event.getActorId());
        assertEquals(organizationId, event.getOrganizationId());
        assertEquals(resourceId, event.getResourceId());
        assertEquals(ActivityEventType.PROJECT_UPDATED, event.getEventType());
        assertEquals(List.of("name"), event.getMetadata().get("changedFields"));
    }

    @Test
    void recordingRejectsAnActorThatDoesNotMatchTheAuthorizedMembership() {
        when(authorizationService.requirePermission(
                organizationId,
                OrganizationPermission.READ_RESOURCES
        )).thenReturn(membership);
        when(membership.getUser()).thenReturn(actor);
        when(actor.getId()).thenReturn(actorId);
        when(currentUserProvider.getCurrentUserId()).thenReturn(UUID.randomUUID());

        assertThrows(IllegalStateException.class, () ->
                activityService.recordEvent(
                        organizationId,
                        ActivityEventType.PROJECT_CREATED,
                        ActivityResourceType.PROJECT,
                        UUID.randomUUID(),
                        null
                )
        );
        verify(activityEventRepository, never()).save(any());
    }

    @Test
    void recordingRequiresActiveOrganizationMembership() {
        when(authorizationService.requirePermission(
                organizationId,
                OrganizationPermission.READ_RESOURCES
        )).thenThrow(new AccessDeniedException("Access denied"));

        assertThrows(AccessDeniedException.class, () ->
                activityService.recordEvent(
                        organizationId,
                        ActivityEventType.PROJECT_CREATED,
                        ActivityResourceType.PROJECT,
                        UUID.randomUUID(),
                        null
                )
        );
        verify(activityEventRepository, never()).save(any());
    }

    @Test
    void activityReadsAreOrganizationScopedAndReturnPaginationMetadata() {
        when(authorizationService.requirePermission(
                organizationId,
                OrganizationPermission.READ_RESOURCES
        )).thenReturn(membership);
        when(actor.getId()).thenReturn(actorId);
        UUID resourceId = UUID.randomUUID();
        when(organization.getId()).thenReturn(organizationId);
        ActivityEvent event = ActivityEvent.create(
                organization,
                actor,
                ActivityEventType.PROJECT_CREATED,
                ActivityResourceType.PROJECT,
                resourceId,
                null
        );
        when(activityEventRepository.findAllByOrganization_IdOrderByCreatedAtDescIdDesc(
                organizationId,
                PageRequest.of(1, 2)
        )).thenReturn(new PageImpl<>(List.of(event), PageRequest.of(1, 2), 3));

        ActivityPageResponse response = activityService.findOrganizationActivity(organizationId, 1, 2);

        assertEquals(1, response.page());
        assertEquals(2, response.size());
        assertEquals(3, response.totalElements());
        assertEquals(2, response.totalPages());
        assertEquals(1, response.items().size());
        assertEquals(resourceId, response.items().getFirst().resourceId());
        verify(authorizationService).requirePermission(
                organizationId,
                OrganizationPermission.READ_RESOURCES
        );
        verify(activityEventRepository).findAllByOrganization_IdOrderByCreatedAtDescIdDesc(
                organizationId,
                PageRequest.of(1, 2)
        );
    }

    @Test
    void paginationRejectsNegativePagesAndSizesOutsideTheSupportedRange() {
        assertThrows(InvalidActivityPaginationException.class, () ->
                activityService.findOrganizationActivity(organizationId, -1, 20)
        );
        assertThrows(InvalidActivityPaginationException.class, () ->
                activityService.findOrganizationActivity(organizationId, 0, 0)
        );
        assertThrows(InvalidActivityPaginationException.class, () ->
                activityService.findOrganizationActivity(
                        organizationId,
                        0,
                        ActivityService.MAX_PAGE_SIZE + 1
                )
        );
        verify(activityEventRepository, never())
                .findAllByOrganization_IdOrderByCreatedAtDescIdDesc(any(), any());
    }

    private void prepareAuthorization() {
        when(authorizationService.requirePermission(
                organizationId,
                OrganizationPermission.READ_RESOURCES
        )).thenReturn(membership);
        when(membership.getUser()).thenReturn(actor);
        when(membership.getOrganization()).thenReturn(organization);
        when(organization.getId()).thenReturn(organizationId);
        when(actor.getId()).thenReturn(actorId);
    }
}
