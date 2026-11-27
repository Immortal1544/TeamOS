package com.teamos.notification.repository;

import com.teamos.notification.entity.Notification;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.repository.Repository;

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
}
