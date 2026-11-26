package com.teamos.organization.util;

import java.util.Locale;
import java.util.regex.Pattern;

public final class OrganizationSlugNormalizer {

    private static final int MAX_LENGTH = 150;
    private static final Pattern SLUG_PATTERN =
            Pattern.compile("^[a-z0-9]+(-[a-z0-9]+)*$");

    private OrganizationSlugNormalizer() {
    }

    public static String normalize(String slug) {
        if (slug == null) {
            throw new IllegalArgumentException("Organization slug must not be null");
        }

        String trimmedSlug = slug.strip();
        if (trimmedSlug.isEmpty()) {
            throw new IllegalArgumentException("Organization slug must not be blank");
        }
        if (trimmedSlug.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("Organization slug must not exceed 150 characters");
        }
        if (trimmedSlug.chars().anyMatch(character -> character > 0x7f)) {
            throw new IllegalArgumentException(
                    "Organization slug must contain only ASCII letters, digits, and hyphens"
            );
        }

        String normalizedSlug = trimmedSlug.toLowerCase(Locale.ROOT);
        if (!SLUG_PATTERN.matcher(normalizedSlug).matches()) {
            throw new IllegalArgumentException(
                    "Organization slug must use letters and digits separated by single hyphens"
            );
        }

        return normalizedSlug;
    }
}
