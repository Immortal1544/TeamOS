package com.teamos.auth.exception;

public class RegistrationConflictException extends RuntimeException {

    public RegistrationConflictException() {
        super("Registration conflicts with an existing account or organization identifier");
    }
}
