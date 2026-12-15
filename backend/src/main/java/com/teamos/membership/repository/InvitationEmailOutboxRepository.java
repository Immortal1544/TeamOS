package com.teamos.membership.repository;

import com.teamos.membership.entity.InvitationEmailOutbox;
import com.teamos.membership.entity.InvitationEmailOutboxStatus;
import org.springframework.data.repository.Repository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface InvitationEmailOutboxRepository
        extends Repository<InvitationEmailOutbox, UUID> {

    InvitationEmailOutbox save(InvitationEmailOutbox outbox);

    Optional<InvitationEmailOutbox> findById(UUID id);

    Optional<InvitationEmailOutbox> findByInvitation_Id(UUID invitationId);

    @Query(value = "SELECT (EXTRACT(EPOCH FROM clock_timestamp()) * 1000)::BIGINT", nativeQuery = true)
    Long currentDatabaseTimeEpochMillis();

    boolean existsByEncryptionKeyIdAndStatusInAndTokenCiphertextIsNotNull(
            String encryptionKeyId,
            Collection<InvitationEmailOutboxStatus> statuses
    );

    @Query(value = """
            SELECT EXISTS (
                SELECT 1
                FROM invitation_email_outbox outbox
                JOIN organization_invitations invitation
                  ON invitation.id = outbox.invitation_id
                WHERE outbox.id = :outboxId
                  AND invitation.status = 'PENDING'
                  AND invitation.expires_at > clock_timestamp()
            )
            """, nativeQuery = true)
    boolean hasDeliverableInvitation(@Param("outboxId") UUID outboxId);

    @Query(value = """
            SELECT *
            FROM invitation_email_outbox
            WHERE status IN ('QUEUED', 'RETRY')
              AND (next_attempt_at IS NULL OR next_attempt_at <= :now)
            ORDER BY next_attempt_at, created_at, id
            LIMIT :batchSize
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<InvitationEmailOutbox> lockEligibleForClaim(
            @Param("now") Instant now,
            @Param("batchSize") int batchSize
    );

    @Query(value = """
            SELECT *
            FROM invitation_email_outbox
            WHERE status = 'PROCESSING'
              AND lease_expires_at <= :now
            ORDER BY lease_expires_at, created_at, id
            LIMIT :batchSize
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<InvitationEmailOutbox> lockExpiredLeases(
            @Param("now") Instant now,
            @Param("batchSize") int batchSize
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select outbox from InvitationEmailOutbox outbox where outbox.id = :id")
    Optional<InvitationEmailOutbox> findByIdForUpdate(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select outbox
            from InvitationEmailOutbox outbox
            where outbox.invitation.id = :invitationId
              and outbox.invitation.organization.id = :organizationId
            """)
    Optional<InvitationEmailOutbox> findByInvitationIdAndOrganizationIdForUpdate(
            @Param("invitationId") UUID invitationId,
            @Param("organizationId") UUID organizationId
    );
}
