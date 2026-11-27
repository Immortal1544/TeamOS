package com.teamos.notification.exception;

public class InvalidNotificationPaginationException extends RuntimeException {

    public InvalidNotificationPaginationException() {
        super("Invalid notification pagination parameters");
    }
}
