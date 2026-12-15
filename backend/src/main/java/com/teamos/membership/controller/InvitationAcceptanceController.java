package com.teamos.membership.controller;

import com.teamos.common.exception.TenantResourceNotFoundException;
import com.teamos.membership.dto.InvitationAcceptanceRequest;
import com.teamos.membership.service.OrganizationInvitationAcceptanceService;
import com.teamos.membership.service.OrganizationInvitationAcceptanceService.AcceptanceOutcome;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/invitations")
public class InvitationAcceptanceController {

    private final OrganizationInvitationAcceptanceService acceptanceService;

    public InvitationAcceptanceController(
            OrganizationInvitationAcceptanceService acceptanceService
    ) {
        this.acceptanceService = acceptanceService;
    }

    @PostMapping("/accept")
    public ResponseEntity<Void> accept(@RequestBody InvitationAcceptanceRequest request) {
        AcceptanceOutcome outcome = acceptanceService.accept(request.token());
        if (outcome == AcceptanceOutcome.EXPIRED) {
            throw new TenantResourceNotFoundException();
        }
        return ResponseEntity.noContent().build();
    }
}
