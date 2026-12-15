package com.teamos.membership.service;

import com.teamos.membership.entity.Membership;
import com.teamos.membership.entity.MembershipRole;
import com.teamos.membership.entity.MembershipStatus;
import com.teamos.membership.repository.MembershipRepository;
import com.teamos.security.CurrentUserProvider;
import com.teamos.user.entity.User;
import com.teamos.user.service.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.util.Optional;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MembershipServiceLockOrderTest {

    @Test
    void locksTargetFirstWhenItsMembershipIdSortsBeforeActor() {
        assertRemovalLocksInAscendingMembershipIdOrder(true);
    }

    @Test
    void locksActorFirstWhenItsMembershipIdSortsBeforeTarget() {
        assertRemovalLocksInAscendingMembershipIdOrder(false);
    }

    private static void assertRemovalLocksInAscendingMembershipIdOrder(boolean targetFirst) {
        UUID organizationId = UUID.randomUUID();
        UUID actorUserId = UUID.randomUUID();
        UUID actorMembershipId = targetFirst ? uuid(2) : uuid(1);
        UUID targetMembershipId = targetFirst ? uuid(1) : uuid(2);
        MembershipRepository repository = mock(MembershipRepository.class);
        CurrentUserProvider currentUserProvider = mock(CurrentUserProvider.class);
        MembershipAuthorizationService authorizationService = mock(MembershipAuthorizationService.class);
        OrganizationEmailLockService organizationEmailLockService = mock(OrganizationEmailLockService.class);
        com.teamos.membership.repository.OrganizationInvitationRepository invitationRepository =
                mock(com.teamos.membership.repository.OrganizationInvitationRepository.class);
        com.teamos.membership.repository.InvitationEmailOutboxRepository outboxRepository =
                mock(com.teamos.membership.repository.InvitationEmailOutboxRepository.class);
        jakarta.persistence.EntityManager entityManager = mock(jakarta.persistence.EntityManager.class);
        UserService userService = mock(UserService.class);
        ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
        MembershipService service = new MembershipService(
                repository,
                currentUserProvider,
                authorizationService,
                organizationEmailLockService,
                invitationRepository,
                outboxRepository,
                entityManager,
                userService,
                eventPublisher);

        User actorUser = mock(User.class);
        User targetUser = mock(User.class);
        Membership actorLocator = mock(Membership.class);
        Membership actor = mock(Membership.class);
        Membership target = mock(Membership.class);
        when(currentUserProvider.getCurrentUserId()).thenReturn(actorUserId);
        when(repository.findByUserIdAndOrganizationId(actorUserId, organizationId))
                .thenReturn(Optional.of(actorLocator));
        when(actorLocator.getId()).thenReturn(actorMembershipId);
        when(repository.findByIdAndOrganizationIdAndUserIdForUpdate(
                actorMembershipId, organizationId, actorUserId)).thenReturn(Optional.of(actor));
        when(repository.findByIdAndOrganizationIdForUpdate(targetMembershipId, organizationId))
                .thenReturn(Optional.of(target));
        when(actor.getUser()).thenReturn(actorUser);
        when(actorUser.getId()).thenReturn(actorUserId);
        when(actor.getRole()).thenReturn(MembershipRole.OWNER);
        when(actor.getStatus()).thenReturn(MembershipStatus.ACTIVE);
        when(target.getId()).thenReturn(targetMembershipId);
        when(target.getUser()).thenReturn(targetUser);
        when(targetUser.getId()).thenReturn(UUID.randomUUID());
        when(targetUser.getEmail()).thenReturn("target@example.com");
        when(target.getRole()).thenReturn(MembershipRole.MEMBER);
        when(target.getStatus()).thenReturn(MembershipStatus.ACTIVE);

        service.removeMember(organizationId, targetMembershipId);

        var ordered = inOrder(repository);
        ordered.verify(repository).findByUserIdAndOrganizationId(actorUserId, organizationId);
        if (targetFirst) {
            ordered.verify(repository).findByIdAndOrganizationIdForUpdate(targetMembershipId, organizationId);
            ordered.verify(repository).findByIdAndOrganizationIdAndUserIdForUpdate(
                    actorMembershipId, organizationId, actorUserId);
        } else {
            ordered.verify(repository).findByIdAndOrganizationIdAndUserIdForUpdate(
                    actorMembershipId, organizationId, actorUserId);
            ordered.verify(repository).findByIdAndOrganizationIdForUpdate(targetMembershipId, organizationId);
        }
        verify(repository).delete(target);
    }

    private static UUID uuid(long leastSignificantBits) {
        return new UUID(0L, leastSignificantBits);
    }
}
