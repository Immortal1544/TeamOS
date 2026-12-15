package com.teamos.membership.service;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OrganizationInvitationTokenServiceTest {

    private static final Pattern URL_SAFE_TOKEN = Pattern.compile("^[A-Za-z0-9_-]{43}$");
    private final OrganizationInvitationTokenService tokenService =
            new OrganizationInvitationTokenService();

    @Test
    void generatedTokensAreUniqueAndUrlSafe() {
        Set<String> tokens = new HashSet<>();

        for (int index = 0; index < 1_000; index++) {
            OrganizationInvitationTokenService.GeneratedToken token = tokenService.generate();
            assertTrue(URL_SAFE_TOKEN.matcher(token.rawToken()).matches());
            assertTrue(tokens.add(token.rawToken()));
            assertEquals(64, token.tokenHash().length());
        }
    }

    @Test
    void hashIsDeterministicAndDifferentTokensHaveDifferentHashes() {
        String firstToken = tokenService.generate().rawToken();
        String secondToken = tokenService.generate().rawToken();

        assertEquals(tokenService.hash(firstToken), tokenService.hash(firstToken));
        assertEquals(
                "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                tokenService.hash("abc")
        );
        assertNotEquals(tokenService.hash(firstToken), tokenService.hash(secondToken));
    }

    @Test
    void canonicalValidationAcceptsGeneratedTokensAndRejectsMalformedEncodings() {
        String generatedToken = tokenService.generate().rawToken();

        assertTrue(tokenService.isValidFormat(generatedToken));
        assertFalse(tokenService.isValidFormat(null));
        assertFalse(tokenService.isValidFormat("short"));
        assertFalse(tokenService.isValidFormat("A".repeat(42) + "+"));
        assertFalse(tokenService.isValidFormat("A".repeat(42) + "B"));
    }

    @Test
    void generatedTokenStringDoesNotExposeRawTokenOrHash() {
        OrganizationInvitationTokenService.GeneratedToken token = tokenService.generate();

        org.junit.jupiter.api.Assertions.assertFalse(token.toString().contains(token.rawToken()));
        org.junit.jupiter.api.Assertions.assertFalse(token.toString().contains(token.tokenHash()));
    }
}
