package com.teamos.auth.dto;

import java.util.UUID;

public record AuthenticatedUserResponse(UUID id, String email) {
}
