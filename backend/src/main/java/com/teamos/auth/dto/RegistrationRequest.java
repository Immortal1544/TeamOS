package com.teamos.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RegistrationRequest(
        @NotBlank
        @Email
        @Size(max = 320)
        String email,
        @NotBlank
        @Size(min = 12, max = 72)
        String password,
        @NotBlank
        @Size(max = 150)
        String organizationName,
        @NotBlank
        @Size(max = 150)
        String organizationSlug
) {

    public RegistrationRequest {
        email = stripIfPresent(email);
        organizationName = stripIfPresent(organizationName);
        organizationSlug = stripIfPresent(organizationSlug);
    }

    private static String stripIfPresent(String value) {
        return value == null ? null : value.strip();
    }

    @Override
    public String toString() {
        return "RegistrationRequest[redacted]";
    }
}
