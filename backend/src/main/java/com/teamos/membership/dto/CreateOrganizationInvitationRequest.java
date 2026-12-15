package com.teamos.membership.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateOrganizationInvitationRequest(
        @NotBlank
        @Email
        @Size(max = 320)
        String email
) {

    public CreateOrganizationInvitationRequest {
        email = email == null ? null : email.strip();
    }
}
