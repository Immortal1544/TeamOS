package com.teamos.membership.controller;

import com.teamos.membership.dto.CreateOrganizationInvitationRequest;
import com.teamos.membership.dto.OrganizationInvitationResponse;
import com.teamos.membership.exception.MembershipConflictException;
import com.teamos.membership.service.OrganizationInvitationService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;
import java.util.List;

@RestController
@RequestMapping("/api/v1/organizations/{organizationId}/invitations")
public class OrganizationInvitationController {

    private final OrganizationInvitationService invitationService;

    public OrganizationInvitationController(OrganizationInvitationService invitationService) {
        this.invitationService = invitationService;
    }

    @PostMapping
    public ResponseEntity<OrganizationInvitationResponse> createInvitation(
            @PathVariable UUID organizationId,
            @Valid @RequestBody CreateOrganizationInvitationRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(invitationService.createInvitation(organizationId, request.email()));
    }

    @GetMapping
    public List<OrganizationInvitationResponse> listInvitations(
            @PathVariable UUID organizationId
    ) {
        return invitationService.listInvitations(organizationId);
    }

    @DeleteMapping("/{invitationId}")
    public ResponseEntity<Void> revokeInvitation(
            @PathVariable UUID organizationId,
            @PathVariable UUID invitationId
    ) {
        if (!invitationService.revokeInvitation(organizationId, invitationId)) {
            throw new MembershipConflictException("Only pending invitations can be revoked");
        }
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{invitationId}/resend")
    public ResponseEntity<OrganizationInvitationResponse> resendFailedInvitation(
            @PathVariable UUID organizationId,
            @PathVariable UUID invitationId
    ) {
        return ResponseEntity.accepted()
                .body(invitationService.resendFailedInvitation(organizationId, invitationId));
    }
}
