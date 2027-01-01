package com.teamos.auth.service;

import com.teamos.auth.config.EmailVerificationProperties;
import com.teamos.auth.crypto.EmailVerificationTokenEncryptionService;
import com.teamos.auth.entity.EmailVerificationIssueReason;
import com.teamos.auth.repository.EmailVerificationRepository;
import com.teamos.user.entity.User;
import com.teamos.user.repository.UserRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class EmailVerificationIssuanceServiceTest {

    private final EmailVerificationProperties properties = new EmailVerificationProperties();
    private final UserRepository userRepository = mock(UserRepository.class);
    private final EmailVerificationRepository verificationRepository =
            mock(EmailVerificationRepository.class);
    private final EmailVerificationTokenService tokenService =
            mock(EmailVerificationTokenService.class);
    private final EmailVerificationTokenEncryptionService encryptionService =
            mock(EmailVerificationTokenEncryptionService.class);
    private final EmailVerificationIssuanceService issuanceService =
            new EmailVerificationIssuanceService(
                    properties,
                    userRepository,
                    verificationRepository,
                    tokenService,
                    encryptionService
            );
    private final User user = mock(User.class);
    private final UUID userId = UUID.randomUUID();

    @Test
    void disabledIssuanceTouchesNothing() {
        assertEquals(Optional.empty(),
                issuanceService.issue(user, EmailVerificationIssueReason.REGISTRATION));

        verifyNoInteractions(userRepository, verificationRepository, tokenService, encryptionService);
    }

    @Test
    void verifiedUserReceivesNoTokenAndKeepsExistingRows() {
        properties.setEnabled(true);
        when(user.getId()).thenReturn(userId);
        when(userRepository.lockAndCheckUnverified(userId)).thenReturn(Optional.of(false));

        assertEquals(Optional.empty(),
                issuanceService.issue(user, EmailVerificationIssueReason.RESEND));

        verifyNoInteractions(verificationRepository, tokenService, encryptionService);
    }

    @Test
    void missingUserIsAnErrorBeforeAnyTokenIsGenerated() {
        properties.setEnabled(true);
        when(user.getId()).thenReturn(userId);
        when(userRepository.lockAndCheckUnverified(userId)).thenReturn(Optional.empty());

        assertThrows(IllegalStateException.class,
                () -> issuanceService.issue(user, EmailVerificationIssueReason.REGISTRATION));

        verifyNoInteractions(verificationRepository, tokenService, encryptionService);
    }
}
