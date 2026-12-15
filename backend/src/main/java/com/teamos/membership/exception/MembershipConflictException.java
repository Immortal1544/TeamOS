package com.teamos.membership.exception;

public class MembershipConflictException extends RuntimeException {

    public MembershipConflictException() {
        this("User is already a member of this organization");
    }

    public MembershipConflictException(String message) {
        super(message);
    }
}
