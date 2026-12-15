package com.teamos.membership.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record InvitationRegistrationRequest(
        String token,
        @NotBlank
        @Email
        @Size(max = 320)
        String email,
        @NotBlank
        @Size(min = 12, max = 72)
        String password
) {

    public InvitationRegistrationRequest {
        email = email == null ? null : email.strip();
    }

    @Override
    public String toString() {
        return "InvitationRegistrationRequest[redacted]";
    }
}
