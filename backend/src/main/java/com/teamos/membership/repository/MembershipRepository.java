package com.teamos.membership.repository;

import com.teamos.membership.entity.Membership;
import com.teamos.membership.entity.MembershipStatus;
import com.teamos.organization.entity.OrganizationStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MembershipRepository extends JpaRepository<Membership, UUID> {

    Optional<Membership> findByUserIdAndOrganizationId(UUID userId, UUID organizationId);

    List<Membership> findByUserId(UUID userId);

    List<Membership> findByOrganizationId(UUID organizationId);

    boolean existsByUserIdAndOrganizationId(UUID userId, UUID organizationId);

    @Query("""
            select membership
            from Membership membership
            join fetch membership.organization organization
            where membership.user.id = :userId
              and membership.status = :membershipStatus
              and organization.status = :organizationStatus
            order by organization.name, organization.id
            """)
    List<Membership> findActiveMembershipsWithActiveOrganizationsByUserId(
            @Param("userId") UUID userId,
            @Param("membershipStatus") MembershipStatus membershipStatus,
            @Param("organizationStatus") OrganizationStatus organizationStatus
    );
}
