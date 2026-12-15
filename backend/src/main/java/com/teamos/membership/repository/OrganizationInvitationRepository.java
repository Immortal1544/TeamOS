package com.teamos.membership.repository;

import com.teamos.membership.dto.InvitationPreviewData;
import com.teamos.membership.dto.OrganizationInvitationResponse;
import com.teamos.membership.email.InvitationEmailDeliveryData;
import com.teamos.membership.entity.OrganizationInvitation;
import com.teamos.membership.entity.OrganizationInvitationStatus;
import com.teamos.membership.entity.InvitationEmailOutboxStatus;
import com.teamos.organization.entity.OrganizationStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrganizationInvitationRepository
        extends Repository<OrganizationInvitation, UUID> {

    OrganizationInvitation save(OrganizationInvitation invitation);

    @Query("""
            select new com.teamos.membership.email.InvitationEmailDeliveryData(
                outbox.id,
                invitation.id,
                invitation.emailNormalized,
                invitation.expiresAt,
                outbox.encryptionKeyId,
                outbox.encryptionNonce,
                outbox.tokenCiphertext
            )
            from OrganizationInvitation invitation, InvitationEmailOutbox outbox
            where outbox.invitation = invitation
              and outbox.id = :outboxId
              and outbox.status = :processingStatus
              and outbox.attemptCount = :attemptNumber
              and outbox.leaseExpiresAt > CURRENT_TIMESTAMP
              and invitation.status = :pendingInvitationStatus
              and invitation.expiresAt > CURRENT_TIMESTAMP
            """)
    Optional<InvitationEmailDeliveryData> findDeliveryDataForCurrentClaim(
            @Param("outboxId") UUID outboxId,
            @Param("attemptNumber") int attemptNumber,
            @Param("processingStatus") InvitationEmailOutboxStatus processingStatus,
            @Param("pendingInvitationStatus")
            OrganizationInvitationStatus pendingInvitationStatus
    );

    Optional<OrganizationInvitation> findByTokenHash(String tokenHash);

    @Query("""
            select new com.teamos.membership.dto.InvitationPreviewData(
                organization.name,
                invitation.expiresAt
            )
            from OrganizationInvitation invitation
            join invitation.organization organization
            where invitation.tokenHash = :tokenHash
              and invitation.status = :pendingStatus
              and invitation.expiresAt > :now
              and organization.status = :activeOrganizationStatus
            """)
    Optional<InvitationPreviewData> findValidPreviewByTokenHash(
            @Param("tokenHash") String tokenHash,
            @Param("pendingStatus") OrganizationInvitationStatus pendingStatus,
            @Param("now") Instant now,
            @Param("activeOrganizationStatus") OrganizationStatus activeOrganizationStatus
    );

    Optional<OrganizationInvitation> findByIdAndOrganization_Id(
            UUID invitationId,
            UUID organizationId
    );

    @Query("""
            select invitation
            from OrganizationInvitation invitation
            left join InvitationEmailOutbox outbox on outbox.invitation = invitation
            where invitation.organization.id = :organizationId
              and (
                  (
                      invitation.status = :pendingStatus
                      and invitation.expiresAt <= :now
                  )
                  or (
                      invitation.status = :expiredStatus
                      and outbox.status in :eligibleDeliveryStatuses
                  )
              )
            order by invitation.emailNormalized asc, invitation.id asc
            """)
    List<OrganizationInvitation> findInvitationsRequiringExpiryWork(
            @Param("organizationId") UUID organizationId,
            @Param("pendingStatus") OrganizationInvitationStatus pendingStatus,
            @Param("expiredStatus") OrganizationInvitationStatus expiredStatus,
            @Param("now") Instant now,
            @Param("eligibleDeliveryStatuses") List<InvitationEmailOutboxStatus> eligibleDeliveryStatuses
    );

    @Query("""
            select new com.teamos.membership.dto.OrganizationInvitationResponse(
                invitation.id,
                invitation.emailNormalized,
                invitation.role,
                invitation.status,
                invitation.expiresAt,
                outbox.status
            )
            from OrganizationInvitation invitation
            left join InvitationEmailOutbox outbox on outbox.invitation = invitation
            where invitation.organization.id = :organizationId
            order by invitation.emailNormalized asc, invitation.id asc
            """)
    List<OrganizationInvitationResponse> findResponsesByOrganizationId(
            @Param("organizationId") UUID organizationId
    );

    List<OrganizationInvitation> findByOrganization_IdAndEmailNormalizedAndStatus(
            UUID organizationId,
            String emailNormalized,
            OrganizationInvitationStatus status
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select invitation
            from OrganizationInvitation invitation
            where invitation.organization.id = :organizationId
              and invitation.emailNormalized = :email
              and invitation.status = :status
            """)
    Optional<OrganizationInvitation> findPendingByOrganizationAndEmailForUpdate(
            @Param("organizationId") UUID organizationId,
            @Param("email") String email,
            @Param("status") OrganizationInvitationStatus status
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select invitation
            from OrganizationInvitation invitation
            where invitation.tokenHash = :tokenHash
            """)
    Optional<OrganizationInvitation> findByTokenHashForUpdate(
            @Param("tokenHash") String tokenHash
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select invitation
            from OrganizationInvitation invitation
            where invitation.id = :invitationId
              and invitation.organization.id = :organizationId
            """)
    Optional<OrganizationInvitation> findByIdAndOrganizationIdForUpdate(
            @Param("invitationId") UUID invitationId,
            @Param("organizationId") UUID organizationId
    );
}
