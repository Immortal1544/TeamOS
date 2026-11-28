package com.teamos.notification.repository;

import com.teamos.notification.entity.Notification;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface NotificationRepository extends Repository<Notification, UUID> {

    Notification save(Notification notification);

    Page<Notification> findAllByRecipient_IdAndOrganization_IdOrderByCreatedAtDescIdDesc(
            UUID recipientId,
            UUID organizationId,
            Pageable pageable
    );

    long countByRecipient_IdAndOrganization_IdAndReadAtIsNull(
            UUID recipientId,
            UUID organizationId
    );

    Optional<Notification> findByIdAndRecipient_IdAndOrganization_Id(
            UUID notificationId,
            UUID recipientId,
            UUID organizationId
    );

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE Notification n
            SET n.readAt = CURRENT_TIMESTAMP
            WHERE n.id = :notificationId
              AND n.recipient.id = :recipientId
              AND n.organization.id = :organizationId
              AND n.readAt IS NULL
            """)
    int markAsReadIfUnread(
            @Param("notificationId") UUID notificationId,
            @Param("recipientId") UUID recipientId,
            @Param("organizationId") UUID organizationId
    );

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE Notification n
            SET n.readAt = CURRENT_TIMESTAMP
            WHERE n.recipient.id = :recipientId
              AND n.organization.id = :organizationId
              AND n.readAt IS NULL
            """)
    int markAllUnreadAsRead(
            @Param("recipientId") UUID recipientId,
            @Param("organizationId") UUID organizationId
    );
}
