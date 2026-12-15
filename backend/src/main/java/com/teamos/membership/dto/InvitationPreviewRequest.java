package com.teamos.membership.dto;

public record InvitationPreviewRequest(String token) {

    @Override
    public String toString() {
        return "InvitationPreviewRequest[token=<redacted>]";
    }
}
