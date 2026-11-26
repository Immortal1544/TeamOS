package com.teamos.organization.controller;

import com.teamos.membership.entity.MembershipRole;
import com.teamos.organization.dto.OrganizationResponse;
import com.teamos.organization.dto.OrganizationSummaryResponse;
import com.teamos.organization.dto.UpdateOrganizationRequest;
import com.teamos.organization.service.OrganizationService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/organizations")
public class OrganizationController {

    private final OrganizationService organizationService;

    public OrganizationController(OrganizationService organizationService) {
        this.organizationService = organizationService;
    }

    @GetMapping
    public List<OrganizationSummaryResponse> findAllForCurrentUser() {
        return organizationService.findAllForCurrentUser().stream()
                .map(organization -> new OrganizationSummaryResponse(
                        organization.id(),
                        organization.name(),
                        organization.slug(),
                        organization.role()
                ))
                .toList();
    }

    @GetMapping("/{organizationId}")
    public OrganizationResponse findById(@PathVariable UUID organizationId) {
        return toResponse(organizationService.findForCurrentUser(organizationId));
    }

    @PatchMapping("/{organizationId}")
    public OrganizationResponse updateName(
            @PathVariable UUID organizationId,
            @Valid @RequestBody UpdateOrganizationRequest request
    ) {
        return toResponse(organizationService.updateName(organizationId, request.name()));
    }

    private static OrganizationResponse toResponse(
            OrganizationService.OrganizationView organization
    ) {
        return new OrganizationResponse(
                organization.id(),
                organization.name(),
                organization.slug(),
                organization.status(),
                organization.role()
        );
    }
}
