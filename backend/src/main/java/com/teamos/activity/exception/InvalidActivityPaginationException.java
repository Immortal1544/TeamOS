package com.teamos.activity.exception;

public class InvalidActivityPaginationException extends RuntimeException {

    public InvalidActivityPaginationException() {
        super("Invalid activity pagination parameters");
    }
}
