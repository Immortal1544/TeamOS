package com.teamos.membership.email;

public final class ResendDeliveryException extends RuntimeException {

    public enum Category {
        RETRYABLE,
        PERMANENT
    }

    private final Category category;
    private final Integer httpStatus;

    public ResendDeliveryException(
            Category category,
            Integer httpStatus,
            String message
    ) {
        super(message);
        this.category = category;
        this.httpStatus = httpStatus;
    }

    public ResendDeliveryException(
            Category category,
            Integer httpStatus,
            String message,
            Throwable cause
    ) {
        super(message, cause);
        this.category = category;
        this.httpStatus = httpStatus;
    }

    public Category getCategory() {
        return category;
    }

    public Integer getHttpStatus() {
        return httpStatus;
    }
}