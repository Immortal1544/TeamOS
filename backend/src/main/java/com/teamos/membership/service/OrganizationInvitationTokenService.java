package com.teamos.membership.service;

import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Objects;
import java.util.regex.Pattern;

@Component
public class OrganizationInvitationTokenService {

    private static final int TOKEN_BYTES = 32;
    private static final Pattern TOKEN_PATTERN = Pattern.compile("[A-Za-z0-9_-]{43}");
    private final SecureRandom secureRandom;

    public OrganizationInvitationTokenService() {
        this(new SecureRandom());
    }

    OrganizationInvitationTokenService(SecureRandom secureRandom) {
        this.secureRandom = Objects.requireNonNull(secureRandom, "SecureRandom must not be null");
    }

    public GeneratedToken generate() {
        byte[] bytes = new byte[TOKEN_BYTES];
        secureRandom.nextBytes(bytes);
        String rawToken = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        return new GeneratedToken(rawToken, hash(rawToken));
    }

    public String hash(String rawToken) {
        Objects.requireNonNull(rawToken, "Raw token must not be null");
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(rawToken.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    public boolean isValidFormat(String rawToken) {
        if (rawToken == null || !TOKEN_PATTERN.matcher(rawToken).matches()) {
            return false;
        }

        try {
            byte[] decodedToken = Base64.getUrlDecoder().decode(rawToken);
            return decodedToken.length == TOKEN_BYTES
                    && Base64.getUrlEncoder()
                    .withoutPadding()
                    .encodeToString(decodedToken)
                    .equals(rawToken);
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    public record GeneratedToken(String rawToken, String tokenHash) {
        public GeneratedToken {
            Objects.requireNonNull(rawToken, "Raw token must not be null");
            Objects.requireNonNull(tokenHash, "Token hash must not be null");
        }

        @Override
        public String toString() {
            return "GeneratedToken[rawToken=<redacted>, tokenHash=<redacted>]";
        }
    }
}
