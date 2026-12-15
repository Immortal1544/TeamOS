package com.teamos.membership.entity;

public enum InvitationEmailOutboxStatus {
    QUEUED,
    PROCESSING,
    RETRY,
    SENT,
    FAILED,
    CANCELLED
}
