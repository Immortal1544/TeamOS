package com.teamos.membership.service;

import com.teamos.auth.repository.EmailVerificationRepository;
import com.teamos.membership.crypto.InvitationEncryptionProperties;
import com.teamos.membership.crypto.InvitationTokenEncryptionService;
import com.teamos.membership.entity.InvitationEmailOutboxStatus;
import com.teamos.membership.repository.InvitationEmailOutboxRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessResourceFailureException;

import java.util.Base64;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InvitationEncryptionKeyRetirementServiceTest {

    private static final Set<InvitationEmailOutboxStatus> TOKEN_RETAINING_STATUSES = Set.of(
            InvitationEmailOutboxStatus.QUEUED,
            InvitationEmailOutboxStatus.PROCESSING,
            InvitationEmailOutboxStatus.RETRY,
            InvitationEmailOutboxStatus.FAILED
    );

    @Mock
    private InvitationEmailOutboxRepository outboxRepository;

    @Mock
    private EmailVerificationRepository emailVerificationRepository;

    private InvitationEncryptionKeyRetirementService retirementService;

    @BeforeEach
    void setUp() {
        InvitationEncryptionProperties properties = new InvitationEncryptionProperties();
        properties.setActiveKeyId("active-v1");
        properties.setActiveKeyBase64(encodedKey((byte) 1));
        properties.setPreviousKeys(Map.of("previous-v1", encodedKey((byte) 2)));
        retirementService = new InvitationEncryptionKeyRetirementService(
                outboxRepository,
                emailVerificationRepository,
                new InvitationTokenEncryptionService(properties)
        );
    }

    @Test
    void configuredPreviousKeyWithNoOutboxReferencesIsSafe() {
        when(outboxRepository.existsByEncryptionKeyIdAndStatusInAndTokenCiphertextIsNotNull(
                "previous-v1",
                TOKEN_RETAINING_STATUSES
        )).thenReturn(false);

        assertDoesNotThrow(() -> retirementService.assertSafeToRetire("previous-v1"));
        verify(outboxRepository).existsByEncryptionKeyIdAndStatusInAndTokenCiphertextIsNotNull(
                "previous-v1",
                TOKEN_RETAINING_STATUSES
        );
    }

    @Test
    void activeKeyCannotBeRetired() {
        assertThrows(
                IllegalArgumentException.class,
                () -> retirementService.assertSafeToRetire("active-v1")
        );
        verify(outboxRepository, never())
                .existsByEncryptionKeyIdAndStatusInAndTokenCiphertextIsNotNull(
                        org.mockito.ArgumentMatchers.anyString(),
                        anyCollection()
                );
    }

    @Test
    void unknownKeyIdFailsClosedBeforeDatabaseCheck() {
        assertThrows(
                IllegalArgumentException.class,
                () -> retirementService.assertSafeToRetire("unknown-v1")
        );
        verify(outboxRepository, never())
                .existsByEncryptionKeyIdAndStatusInAndTokenCiphertextIsNotNull(
                        org.mockito.ArgumentMatchers.anyString(),
                        anyCollection()
                );
    }

    @Test
    void malformedKeyIdFailsClosedBeforeDatabaseCheck() {
        assertThrows(
                IllegalArgumentException.class,
                () -> retirementService.assertSafeToRetire("bad key id")
        );
        verify(outboxRepository, never())
                .existsByEncryptionKeyIdAndStatusInAndTokenCiphertextIsNotNull(
                        org.mockito.ArgumentMatchers.anyString(),
                        anyCollection()
                );
    }

    @Test
    void referencedKeyCannotBeRetired() {
        when(outboxRepository.existsByEncryptionKeyIdAndStatusInAndTokenCiphertextIsNotNull(
                "previous-v1",
                TOKEN_RETAINING_STATUSES
        )).thenReturn(true);

        assertThrows(
                IllegalStateException.class,
                () -> retirementService.assertSafeToRetire("previous-v1")
        );
    }

    @Test
    void repositoryFailurePropagatesInsteadOfReportingKeySafe() {
        when(outboxRepository.existsByEncryptionKeyIdAndStatusInAndTokenCiphertextIsNotNull(
                "previous-v1",
                TOKEN_RETAINING_STATUSES
        )).thenThrow(new DataAccessResourceFailureException("database unavailable"));

        assertThrows(
                DataAccessResourceFailureException.class,
                () -> retirementService.assertSafeToRetire("previous-v1")
        );
    }

    @Test
    void keyReferencedOnlyByAnEmailVerificationCannotBeRetired() {
        when(emailVerificationRepository
                .existsByEncryptionKeyIdAndTokenCiphertextIsNotNull("previous-v1"))
                .thenReturn(true);

        assertThrows(
                IllegalStateException.class,
                () -> retirementService.assertSafeToRetire("previous-v1")
        );
    }

    @Test
    void keyUnusedByBothTablesIsSafe() {
        assertDoesNotThrow(() -> retirementService.assertSafeToRetire("previous-v1"));

        verify(outboxRepository).existsByEncryptionKeyIdAndStatusInAndTokenCiphertextIsNotNull(
                "previous-v1",
                TOKEN_RETAINING_STATUSES
        );
        verify(emailVerificationRepository)
                .existsByEncryptionKeyIdAndTokenCiphertextIsNotNull("previous-v1");
    }

    @Test
    void verificationRepositoryFailurePropagatesInsteadOfReportingKeySafe() {
        when(emailVerificationRepository
                .existsByEncryptionKeyIdAndTokenCiphertextIsNotNull("previous-v1"))
                .thenThrow(new DataAccessResourceFailureException("database unavailable"));

        assertThrows(
                DataAccessResourceFailureException.class,
                () -> retirementService.assertSafeToRetire("previous-v1")
        );
    }

    @Test
    void invalidKeyIdsQueryNeitherTable() {
        for (String keyId : new String[] {"active-v1", "unknown-v1", "bad key id"}) {
            assertThrows(
                    IllegalArgumentException.class,
                    () -> retirementService.assertSafeToRetire(keyId)
            );
        }

        verifyNoInteractions(outboxRepository, emailVerificationRepository);
    }

    private static String encodedKey(byte value) {
        byte[] key = new byte[32];
        Arrays.fill(key, value);
        return Base64.getEncoder().encodeToString(key);
    }
}
