package com.teamos.membership.entity;

import com.teamos.organization.entity.Organization;
import com.teamos.user.entity.User;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OrganizationInvitationTest {

    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Test
    void invitationStartsPendingWithMemberRoleAndOnlyHash() {
        OrganizationInvitation invitation = createInvitation();

        assertEquals(OrganizationInvitationStatus.PENDING, invitation.getStatus());
        assertEquals(MembershipRole.MEMBER, invitation.getRole());
        assertEquals("a".repeat(64), invitation.getTokenHash());
        assertNull(invitation.getAcceptedAt());
        assertNull(invitation.getRevokedAt());
    }

    @Test
    void pendingInvitationCanBeAcceptedBeforeExpiry() {
        OrganizationInvitation invitation = createInvitation();

        invitation.accept(NOW.plusSeconds(1));

        assertEquals(OrganizationInvitationStatus.ACCEPTED, invitation.getStatus());
        assertEquals(NOW.plusSeconds(1), invitation.getAcceptedAt());
        assertNull(invitation.getRevokedAt());
    }

    @Test
    void pendingInvitationCanBeRevoked() {
        OrganizationInvitation invitation = createInvitation();

        invitation.revoke(NOW.plusSeconds(1));

        assertEquals(OrganizationInvitationStatus.REVOKED, invitation.getStatus());
        assertEquals(NOW.plusSeconds(1), invitation.getRevokedAt());
        assertNull(invitation.getAcceptedAt());
    }

    @Test
    void revokingWithNullTimeLeavesPendingInvitationUnchanged() {
        OrganizationInvitation invitation = createInvitation();

        assertThrows(NullPointerException.class, () -> invitation.revoke(null));

        assertEquals(OrganizationInvitationStatus.PENDING, invitation.getStatus());
        assertNull(invitation.getRevokedAt());
    }

    @Test
    void pendingInvitationCanExpireOnlyAtOrAfterExpiry() {
        OrganizationInvitation invitation = createInvitation();

        assertThrows(IllegalStateException.class, () -> invitation.expire(NOW.plusSeconds(9)));
        invitation.expire(NOW.plusSeconds(10));

        assertEquals(OrganizationInvitationStatus.EXPIRED, invitation.getStatus());
        assertThrows(IllegalStateException.class, () -> invitation.accept(NOW.plusSeconds(1)));
    }

    @Test
    void completedInvitationCannotTransitionAgain() {
        OrganizationInvitation invitation = createInvitation();
        invitation.accept(NOW.plusSeconds(1));

        assertThrows(IllegalStateException.class, () -> invitation.revoke(NOW.plusSeconds(2)));
        assertThrows(IllegalStateException.class, () -> invitation.expire(NOW.plusSeconds(20)));
    }

    @Test
    void expiredInvitationCannotBeAccepted() {
        OrganizationInvitation invitation = createInvitation();

        assertThrows(IllegalStateException.class, () -> invitation.accept(NOW.plusSeconds(10)));
        assertEquals(OrganizationInvitationStatus.PENDING, invitation.getStatus());
    }

    private OrganizationInvitation createInvitation() {
        Organization organization = BeanUtils.instantiateClass(Organization.class);
        ReflectionTestUtils.setField(organization, "id", UUID.randomUUID());
        User inviter = BeanUtils.instantiateClass(User.class);
        ReflectionTestUtils.setField(inviter, "id", UUID.randomUUID());

        return OrganizationInvitation.create(
                organization,
                inviter,
                "member@example.com",
                "a".repeat(64),
                NOW.plusSeconds(10)
        );
    }
}
