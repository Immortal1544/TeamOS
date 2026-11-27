package com.teamos.activity.repository;

import com.teamos.activity.entity.ActivityEvent;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.repository.Repository;

import java.util.UUID;

public interface ActivityEventRepository extends Repository<ActivityEvent, UUID> {

    ActivityEvent save(ActivityEvent event);

    Page<ActivityEvent> findAllByOrganization_IdOrderByCreatedAtDescIdDesc(
            UUID organizationId,
            Pageable pageable
    );
}
