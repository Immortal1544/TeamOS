package com.teamos.membership.exception;

public class InvalidInvitationRegistrationException extends RuntimeException {

    public InvalidInvitationRegistrationException() {
        super("Invitation registration details are invalid");
    }
}
