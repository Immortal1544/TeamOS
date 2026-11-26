package com.teamos.user.util;

import java.util.Locale;

public final class EmailNormalizer {

    private EmailNormalizer() {
    }

    public static String normalize(String email) {
        if (email == null) {
            throw new IllegalArgumentException("Email must not be null");
        }

        String normalizedEmail = email.strip();
        if (normalizedEmail.isEmpty()) {
            throw new IllegalArgumentException("Email must not be blank");
        }

        return normalizedEmail.toLowerCase(Locale.ROOT);
    }
}
