package com.teamos.membership.dto;

public record InvitationAcceptanceRequest(String token) {

    @Override
    public String toString() {
        return "InvitationAcceptanceRequest[token=<redacted>]";
    }
}
