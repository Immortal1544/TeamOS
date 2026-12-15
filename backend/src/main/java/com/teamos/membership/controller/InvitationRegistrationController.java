package com.teamos.membership.controller;

import com.teamos.common.exception.TenantResourceNotFoundException;
import com.teamos.membership.dto.InvitationRegistrationRequest;
import com.teamos.membership.service.InvitationRegistrationService;
import com.teamos.membership.service.InvitationRegistrationService.RegistrationOutcome;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/invitations")
public class InvitationRegistrationController {

    private final InvitationRegistrationService invitationRegistrationService;

    public InvitationRegistrationController(
            InvitationRegistrationService invitationRegistrationService
    ) {
        this.invitationRegistrationService = invitationRegistrationService;
    }

    @PostMapping("/register")
    public ResponseEntity<Void> register(
            @Valid @RequestBody InvitationRegistrationRequest request
    ) {
        RegistrationOutcome outcome = invitationRegistrationService.register(request);
        if (outcome == RegistrationOutcome.EXPIRED) {
            throw new TenantResourceNotFoundException();
        }
        return ResponseEntity.status(HttpStatus.CREATED).build();
    }
}
