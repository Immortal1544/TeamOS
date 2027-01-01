package com.teamos.auth.repository;

import com.teamos.auth.entity.EmailVerification;
import com.teamos.auth.entity.EmailVerificationIssueReason;
import com.teamos.auth.entity.EmailVerificationStatus;
import com.teamos.common.crypto.AesGcmKeyRing;
import com.teamos.config.PostgreSqlTestContainerConfiguration;
import com.teamos.membership.service.InvitationEncryptionKeyRetirementService;
import com.teamos.user.entity.User;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@Import(PostgreSqlTestContainerConfiguration.class)
@TestPropertySource(properties = {
        "teamos.invitations.encryption.active-key-id=test-key-v1",
        "teamos.invitations.encryption.active-key-base64=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        "teamos.invitations.encryption.previous-keys.previous-v1="
                + "AgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgI="
})
@Transactional
class EmailVerificationRepositoryTest {

    @Autowired
    private EmailVerificationRepository repository;

    @Autowired
    private InvitationEncryptionKeyRetirementService retirementService;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void savedRowReloadsWithAllFields() {
        User user = persistUser();
        Instant nextAttemptAt = Instant.now();
        Instant expiresAt = nextAttemptAt.plus(1, ChronoUnit.DAYS);
        String tokenHash = tokenHash();
        UUID id = UUID.randomUUID();

        repository.save(EmailVerification.queued(
                id, user, EmailVerificationIssueReason.RESEND, tokenHash,
                sealed("test-key-v1"), nextAttemptAt, expiresAt));
        flushAndClear();

        EmailVerification reloaded = repository.findById(id).orElseThrow();
        assertEquals(user.getId(), reloaded.getUserId());
        assertEquals(EmailVerificationIssueReason.RESEND, reloaded.getIssueReason());
        assertEquals(tokenHash, reloaded.getTokenHash());
        assertEquals(EmailVerificationStatus.QUEUED, reloaded.getStatus());
        assertEquals(0, reloaded.getAttemptCount());
        assertEquals(nextAttemptAt.truncatedTo(ChronoUnit.MICROS), reloaded.getNextAttemptAt());
        assertEquals(expiresAt.truncatedTo(ChronoUnit.MICROS), reloaded.getExpiresAt());
        assertEquals("test-key-v1", reloaded.getEncryptionKeyId());
        assertArrayEquals(sealed("test-key-v1").nonce(), reloaded.getEncryptionNonce());
        assertArrayEquals(sealed("test-key-v1").ciphertext(), reloaded.getTokenCiphertext());
        assertNotNull(reloaded.getIssuedAt());
        assertNotNull(reloaded.getCreatedAt());
        assertNull(reloaded.getConsumedAt());
        assertNull(reloaded.getInvalidatedAt());
        assertNull(reloaded.getLeaseExpiresAt());
        assertNull(reloaded.getProviderMessageId());
    }

    @Test
    void mergedInstanceReceivesTheDatabaseIssueTimeOnFlush() {
        EmailVerification original = verification(persistUser(), "test-key-v1");

        EmailVerification managed = repository.save(original);
        assertNotSame(original, managed);
        assertNull(managed.getIssuedAt());
        entityManager.flush();

        OffsetDateTime stored = jdbcTemplate.queryForObject(
                "select issued_at from email_verifications where id = ?",
                OffsetDateTime.class,
                managed.getId());
        assertNotNull(stored);
        assertEquals(stored.toInstant(), managed.getIssuedAt());
        assertNull(original.getIssuedAt());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void savingOutsideATransactionReturnsTheDatabaseIssueTime() {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        User user = transaction.execute(status -> persistUser());
        try {
            EmailVerification saved = repository.save(verification(user, "test-key-v1"));

            assertNotNull(saved.getIssuedAt());
        } finally {
            jdbcTemplate.update("delete from email_verifications where user_id = ?", user.getId());
            jdbcTemplate.update("delete from users where id = ?", user.getId());
        }
    }

    @Test
    void findsByTokenHashAndLiveRowByUserUntilClosed() {
        User user = persistUser();
        EmailVerification saved = repository.save(verification(user, "test-key-v1"));
        flushAndClear();

        assertEquals(saved.getId(),
                repository.findByTokenHash(saved.getTokenHash()).orElseThrow().getId());
        assertEquals(saved.getId(),
                repository.findLiveByUserId(user.getId()).orElseThrow().getId());
        assertTrue(repository.findByTokenHash(tokenHash()).isEmpty());
        assertTrue(repository.findLiveByUserId(UUID.randomUUID()).isEmpty());

        // SENT stays live until something closes it.
        jdbcTemplate.update("""
                update email_verifications
                set status = 'SENT', provider_message_id = 'message-id', token_ciphertext = null,
                    encryption_nonce = null, encryption_key_id = null
                where id = ?
                """, saved.getId());
        assertTrue(repository.findLiveByUserId(user.getId()).isPresent());

        jdbcTemplate.update(
                "update email_verifications set consumed_at = clock_timestamp() where id = ?",
                saved.getId());
        entityManager.clear();

        assertTrue(repository.findLiveByUserId(user.getId()).isEmpty());
        assertTrue(repository.findByTokenHash(saved.getTokenHash()).isPresent());
    }

    @Test
    void encryptedMaterialIsCopiedAndNeverRendered() {
        AesGcmKeyRing.Sealed sealed = sealed("test-key-v1");
        String tokenHash = tokenHash();
        EmailVerification verification = EmailVerification.queued(
                UUID.randomUUID(), persistUser(), EmailVerificationIssueReason.REGISTRATION,
                tokenHash, sealed, Instant.now(), Instant.now().plusSeconds(60));

        byte[] returned = verification.getTokenCiphertext();
        returned[0] ^= 1;
        verification.getEncryptionNonce()[0] ^= 1;

        assertArrayEquals(sealed.ciphertext(), verification.getTokenCiphertext());
        assertArrayEquals(sealed.nonce(), verification.getEncryptionNonce());
        String rendered = verification.toString();
        assertFalse(rendered.contains(tokenHash));
        assertFalse(rendered.contains("test-key-v1"));
        assertFalse(rendered.contains(verification.getUserId().toString()));
    }

    @Test
    void factoryRejectsUnusableMaterial() {
        User user = persistUser();
        String hash = tokenHash();

        assertRejected(user, "short", sealed("test-key-v1"));
        assertRejected(user, hash, new AesGcmKeyRing.Sealed("bad key", new byte[12], new byte[16]));
        assertRejected(user, hash, new AesGcmKeyRing.Sealed("key-v1", new byte[11], new byte[16]));
        assertRejected(user, hash, new AesGcmKeyRing.Sealed("key-v1", new byte[12], new byte[15]));
    }

    @Test
    void previousKeyCannotBeRetiredWhileAVerificationStillHoldsCiphertext() {
        assertDoesNotThrow(() -> retirementService.assertSafeToRetire("previous-v1"));
        EmailVerification saved = repository.save(verification(persistUser(), "previous-v1"));
        entityManager.flush();

        assertTrue(repository.existsByEncryptionKeyIdAndTokenCiphertextIsNotNull("previous-v1"));
        assertThrows(IllegalStateException.class,
                () -> retirementService.assertSafeToRetire("previous-v1"));

        jdbcTemplate.update("""
                update email_verifications
                set status = 'CANCELLED', invalidated_at = clock_timestamp(),
                    token_ciphertext = null, encryption_nonce = null, encryption_key_id = null
                where id = ?
                """, saved.getId());

        assertFalse(repository.existsByEncryptionKeyIdAndTokenCiphertextIsNotNull("previous-v1"));
        assertDoesNotThrow(() -> retirementService.assertSafeToRetire("previous-v1"));
    }

    private void assertRejected(User user, String tokenHash, AesGcmKeyRing.Sealed sealed) {
        assertThrows(IllegalArgumentException.class, () -> EmailVerification.queued(
                UUID.randomUUID(), user, EmailVerificationIssueReason.REGISTRATION,
                tokenHash, sealed, Instant.now(), Instant.now().plusSeconds(60)));
    }

    private EmailVerification verification(User user, String keyId) {
        return EmailVerification.queued(
                UUID.randomUUID(), user, EmailVerificationIssueReason.REGISTRATION,
                tokenHash(), sealed(keyId), Instant.now(), Instant.now().plusSeconds(3600));
    }

    private User persistUser() {
        User user = User.createForRegistration(UUID.randomUUID() + "@example.com", "test-hash");
        entityManager.persist(user);
        entityManager.flush();
        return user;
    }

    private void flushAndClear() {
        entityManager.flush();
        entityManager.clear();
    }

    private static String tokenHash() {
        return (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "");
    }

    private static AesGcmKeyRing.Sealed sealed(String keyId) {
        byte[] nonce = new byte[12];
        byte[] ciphertext = new byte[32];
        Arrays.fill(nonce, (byte) 3);
        Arrays.fill(ciphertext, (byte) 4);
        return new AesGcmKeyRing.Sealed(keyId, nonce, ciphertext);
    }
}
