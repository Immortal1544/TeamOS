package com.teamos.membership.controller;

import com.teamos.membership.dto.AddOrganizationMemberRequest;
import com.teamos.membership.dto.ChangeOrganizationMemberRoleRequest;
import com.teamos.membership.dto.OrganizationMemberResponse;
import com.teamos.membership.entity.Membership;
import com.teamos.membership.service.MembershipService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/organizations/{organizationId}/members")
public class MembershipController {

    private final MembershipService membershipService;

    public MembershipController(MembershipService membershipService) {
        this.membershipService = membershipService;
    }

    @GetMapping
    public List<OrganizationMemberResponse> listMembers(
            @PathVariable UUID organizationId
    ) {
        return membershipService.listOrganizationMembers(organizationId).stream()
                .map(MembershipController::toResponse)
                .toList();
    }

    @PostMapping
    public ResponseEntity<OrganizationMemberResponse> addMember(
            @PathVariable UUID organizationId,
            @Valid @RequestBody AddOrganizationMemberRequest request
    ) {
        Membership membership = membershipService.addMember(organizationId, request.email());
        return ResponseEntity.status(HttpStatus.CREATED).body(toResponse(membership));
    }

    @PatchMapping("/{membershipId}/role")
    public OrganizationMemberResponse changeMemberRole(
            @PathVariable UUID organizationId,
            @PathVariable UUID membershipId,
            @Valid @RequestBody ChangeOrganizationMemberRoleRequest request
    ) {
        return membershipService.changeMemberRole(
                organizationId,
                membershipId,
                request.role()
        );
    }

    @DeleteMapping("/{membershipId}")
    public ResponseEntity<Void> removeMember(
            @PathVariable UUID organizationId,
            @PathVariable UUID membershipId
    ) {
        membershipService.removeMember(organizationId, membershipId);
        return ResponseEntity.noContent().build();
    }

    private static OrganizationMemberResponse toResponse(Membership membership) {
        return new OrganizationMemberResponse(
                membership.getId(),
                membership.getUser().getId(),
                membership.getUser().getEmail(),
                membership.getRole(),
                membership.getStatus(),
                membership.getCreatedAt()
        );
    }
}
