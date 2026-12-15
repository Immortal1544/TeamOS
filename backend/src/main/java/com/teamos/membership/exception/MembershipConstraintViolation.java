package com.teamos.membership.exception;

import org.hibernate.exception.ConstraintViolationException;

public final class MembershipConstraintViolation {

    private static final String DUPLICATE_MEMBERSHIP_CONSTRAINT =
            "uq_memberships_user_organization";

    private MembershipConstraintViolation() {
    }

    public static boolean isDuplicateMembership(Throwable exception) {
        Throwable cause = exception;
        while (cause != null) {
            if (cause instanceof ConstraintViolationException violation
                    && DUPLICATE_MEMBERSHIP_CONSTRAINT.equals(violation.getConstraintName())) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }
}
