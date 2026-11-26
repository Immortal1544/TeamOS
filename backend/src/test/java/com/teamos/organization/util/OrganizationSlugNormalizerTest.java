package com.teamos.organization.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EmptySource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OrganizationSlugNormalizerTest {

    @ParameterizedTest
    @CsvSource({
            "Acme, acme",
            "'  Acme  ', acme",
            "' Team-42 ', team-42",
            "Q4-2026, q4-2026"
    })
    void normalizesValidSlug(String slug, String expected) {
        assertEquals(expected, OrganizationSlugNormalizer.normalize(slug));
    }

    @ParameterizedTest
    @NullSource
    @EmptySource
    @ValueSource(strings = {
            "   ",
            "acme labs",
            "acme_labs",
            "acme!",
            "-acme",
            "acme-",
            "acme--labs",
            "équipe"
    })
    void rejectsInvalidSlug(String slug) {
        assertThrows(IllegalArgumentException.class, () -> OrganizationSlugNormalizer.normalize(slug));
    }

    @Test
    void acceptsSlugOfExactly150Characters() {
        String slug = "a".repeat(150);

        assertEquals(slug, OrganizationSlugNormalizer.normalize(slug));
    }

    @Test
    void rejectsSlugLongerThan150Characters() {
        String slug = "a".repeat(151);

        assertThrows(IllegalArgumentException.class, () -> OrganizationSlugNormalizer.normalize(slug));
    }

    @Test
    void usesLocaleRootForLowercasing() {
        Locale originalLocale = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            assertEquals("i", OrganizationSlugNormalizer.normalize("I"));
        } finally {
            Locale.setDefault(originalLocale);
        }
    }
}
