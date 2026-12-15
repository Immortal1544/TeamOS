package com.teamos.membership.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AddOrganizationMemberRequest(
        @NotBlank
        @Email
        @Size(max = 320)
        String email
) {

    public AddOrganizationMemberRequest {
        email = email == null ? null : email.strip();
    }
}
