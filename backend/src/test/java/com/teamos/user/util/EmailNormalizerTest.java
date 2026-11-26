package com.teamos.user.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EmptySource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EmailNormalizerTest {

    @ParameterizedTest
    @CsvSource({
            "User@example.com, user@example.com",
            "'  User@Example.com  ', user@example.com",
            "' A.Li+news@Example.COM ', a.li+news@example.com"
    })
    void normalizesEmail(String email, String expected) {
        assertEquals(expected, EmailNormalizer.normalize(email));
    }

    @ParameterizedTest
    @NullSource
    @EmptySource
    @ValueSource(strings = {"   ", "\t\n"})
    void rejectsNullOrBlankEmail(String email) {
        assertThrows(IllegalArgumentException.class, () -> EmailNormalizer.normalize(email));
    }

    @Test
    void usesLocaleRootForLowercasing() {
        Locale originalLocale = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            assertEquals("i@example.com", EmailNormalizer.normalize("I@EXAMPLE.COM"));
        } finally {
            Locale.setDefault(originalLocale);
        }
    }
}
