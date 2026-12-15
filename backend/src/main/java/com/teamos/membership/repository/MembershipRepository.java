package com.teamos.membership.repository;

import com.teamos.membership.entity.Membership;
import com.teamos.membership.entity.MembershipStatus;
import com.teamos.organization.entity.OrganizationStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface MembershipRepository extends JpaRepository<Membership, UUID> {

    Optional<Membership> findByUserIdAndOrganizationId(UUID userId, UUID organizationId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select membership
            from Membership membership
            where membership.user.id = :userId
              and membership.organization.id = :organizationId
            """)
    Optional<Membership> findByUserIdAndOrganizationIdForUpdate(
            @Param("userId") UUID userId,
            @Param("organizationId") UUID organizationId
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select membership
            from Membership membership
            where membership.id = :membershipId
              and membership.organization.id = :organizationId
              and membership.user.id = :userId
            """)
    Optional<Membership> findByIdAndOrganizationIdAndUserIdForUpdate(
            @Param("membershipId") UUID membershipId,
            @Param("organizationId") UUID organizationId,
            @Param("userId") UUID userId
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select membership
            from Membership membership
            where membership.id = :membershipId
              and membership.organization.id = :organizationId
            """)
    Optional<Membership> findByIdAndOrganizationIdForUpdate(
            @Param("membershipId") UUID membershipId,
            @Param("organizationId") UUID organizationId
    );

    List<Membership> findByUserId(UUID userId);

    List<Membership> findByOrganizationId(UUID organizationId);

    @Query("""
            select membership
            from Membership membership
            join fetch membership.user
            where membership.organization.id = :organizationId
            order by membership.createdAt, membership.id
            """)
    List<Membership> findMembersWithUsersByOrganizationId(
            @Param("organizationId") UUID organizationId
    );

    boolean existsByUserIdAndOrganizationId(UUID userId, UUID organizationId);

    boolean existsByUserIdAndOrganizationIdAndStatus(
            UUID userId,
            UUID organizationId,
            MembershipStatus status
    );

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
