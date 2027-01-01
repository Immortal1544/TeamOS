package com.teamos.auth.service;

import org.junit.jupiter.api.Test;

import java.util.Base64;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EmailVerificationTokenServiceTest {

    private final EmailVerificationTokenService tokenService = new EmailVerificationTokenService();

    @Test
    void generatesUniqueUrlSafeTokensOfThirtyTwoBytesWithMatchingHashes() {
        Set<String> tokens = new HashSet<>();

        for (int index = 0; index < 1_000; index++) {
            EmailVerificationTokenService.GeneratedToken token = tokenService.generate();

            assertTrue(token.rawToken().matches("[A-Za-z0-9_-]{43}"));
            assertEquals(32, Base64.getUrlDecoder().decode(token.rawToken()).length);
            assertEquals(tokenService.hash(token.rawToken()), token.tokenHash());
            assertTrue(tokens.add(token.rawToken()));
        }
    }

    @Test
    void hashesWithSha256AsLowercaseHex() {
        assertEquals(
                "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                tokenService.hash("abc")
        );
    }

    @Test
    void generatedTokenStringExposesNeitherTokenNorHash() {
        EmailVerificationTokenService.GeneratedToken token = tokenService.generate();

        assertFalse(token.toString().contains(token.rawToken()));
        assertFalse(token.toString().contains(token.tokenHash()));
    }
}
