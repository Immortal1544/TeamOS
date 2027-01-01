package com.teamos.auth.entity;

/** Delivery state. Whether the token is still usable is tracked separately. */
public enum EmailVerificationStatus {
    QUEUED,
    PROCESSING,
    RETRY,
    SENT,
    FAILED,
    CANCELLED
}
