package com.teamos.auth.dto;

public record CsrfTokenResponse(String token, String headerName) {
}
