package com.teamos.auth.exception;

import org.springframework.http.HttpStatus;

public class PasswordChangeException extends RuntimeException {

    private final HttpStatus status;

    public PasswordChangeException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }
}
