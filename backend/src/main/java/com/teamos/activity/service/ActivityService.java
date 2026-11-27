package com.teamos.activity.service;

import com.teamos.activity.dto.ActivityPageResponse;
import com.teamos.activity.dto.ActivityResponse;
import com.teamos.activity.entity.ActivityEvent;
import com.teamos.activity.entity.ActivityEventType;
import com.teamos.activity.entity.ActivityMetadata;
import com.teamos.activity.entity.ActivityResourceType;
import com.teamos.activity.exception.InvalidActivityPaginationException;
import com.teamos.activity.repository.ActivityEventRepository;
import com.teamos.membership.entity.Membership;
import com.teamos.membership.service.MembershipAuthorizationService;
import com.teamos.membership.service.OrganizationPermission;
import com.teamos.security.CurrentUserProvider;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class ActivityService {

    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 100;

    private final ActivityEventRepository activityEventRepository;
    private final MembershipAuthorizationService authorizationService;
    private final CurrentUserProvider currentUserProvider;

    public ActivityService(
            ActivityEventRepository activityEventRepository,
            MembershipAuthorizationService authorizationService,
            CurrentUserProvider currentUserProvider
    ) {
        this.activityEventRepository = activityEventRepository;
        this.authorizationService = authorizationService;
        this.currentUserProvider = currentUserProvider;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordEvent(
            UUID organizationId,
            ActivityEventType eventType,
            ActivityResourceType resourceType,
            UUID resourceId,
            ActivityMetadata metadata
    ) {
        if (organizationId == null || resourceId == null) {
            throw new IllegalArgumentException("Organization and resource IDs are required");
        }
        ActivityMetadata.validateFor(eventType, resourceType, metadata);

        Membership membership = authorizationService.requirePermission(
                organizationId,
                OrganizationPermission.READ_RESOURCES
        );
        UUID actorId = Objects.requireNonNull(
                currentUserProvider.getCurrentUserId(),
                "Authenticated user ID must not be null"
        );
        if (!actorId.equals(membership.getUser().getId())) {
            throw new IllegalStateException("Authenticated actor does not match authorized membership");
        }

        activityEventRepository.save(ActivityEvent.create(
                membership.getOrganization(),
                membership.getUser(),
                eventType,
                resourceType,
                resourceId,
                metadata
        ));
    }

    @Transactional(readOnly = true)
    public ActivityPageResponse findOrganizationActivity(
            UUID organizationId,
            int page,
            int size
    ) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new InvalidActivityPaginationException();
        }

        authorizationService.requirePermission(
                organizationId,
                OrganizationPermission.READ_RESOURCES
        );

        Page<ActivityEvent> events = activityEventRepository
                .findAllByOrganization_IdOrderByCreatedAtDescIdDesc(
                        organizationId,
                        PageRequest.of(page, size)
                );
        List<ActivityResponse> items = events.getContent().stream()
                .map(ActivityService::toResponse)
                .toList();
        return new ActivityPageResponse(
                items,
                events.getNumber(),
                events.getSize(),
                events.getTotalElements(),
                events.getTotalPages(),
                events.hasNext(),
                events.hasPrevious()
        );
    }

    private static ActivityResponse toResponse(ActivityEvent event) {
        return new ActivityResponse(
                event.getId(),
                event.getOrganizationId(),
                event.getActorId(),
                event.getEventType(),
                event.getResourceType(),
                event.getResourceId(),
                event.getMetadata(),
                event.getCreatedAt()
        );
    }
}
