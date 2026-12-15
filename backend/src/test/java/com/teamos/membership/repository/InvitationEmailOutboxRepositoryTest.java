package com.teamos.membership.repository;

import com.teamos.config.PostgreSqlTestContainerConfiguration;
import com.teamos.membership.crypto.InvitationEncryptionContext;
import com.teamos.membership.crypto.InvitationEncryptionProperties;
import com.teamos.membership.crypto.InvitationTokenEncryptionService;
import com.teamos.membership.crypto.InvitationTokenEncryptionService.EncryptedInvitationToken;
import com.teamos.membership.entity.InvitationEmailOutbox;
import com.teamos.membership.entity.InvitationEmailOutboxStatus;
import com.teamos.membership.entity.OrganizationInvitation;
import com.teamos.membership.service.OrganizationInvitationTokenService;
import com.teamos.organization.entity.Organization;
import com.teamos.organization.entity.OrganizationStatus;
import com.teamos.user.entity.User;
import jakarta.persistence.EntityManager;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@Import(PostgreSqlTestContainerConfiguration.class)
@Transactional
class InvitationEmailOutboxRepositoryTest {

    private final InvitationEmailOutboxRepository outboxRepository;
    private final EntityManager entityManager;

    @Autowired
    InvitationEmailOutboxRepositoryTest(
            InvitationEmailOutboxRepository outboxRepository,
            EntityManager entityManager
    ) {
        this.outboxRepository = outboxRepository;
        this.entityManager = entityManager;
    }

    @Test
    void persistsOutboxAlongsideExistingInvitationSchema() {
        TestData data = createTestData();
        UUID outboxId = UUID.randomUUID();
        InvitationEncryptionContext context = new InvitationEncryptionContext(
                outboxId,
                data.invitation().getId()
        );
        InvitationTokenEncryptionService encryptionService = encryptionService();
        EncryptedInvitationToken encryptedToken = encryptionService.encrypt(context, data.rawToken());
        InvitationEmailOutbox outbox = InvitationEmailOutbox.queued(
                context,
                data.invitation(),
                encryptedToken,
                Instant.now()
        );
        outboxRepository.save(outbox);
        entityManager.flush();
        entityManager.clear();

        InvitationEmailOutbox persisted = outboxRepository
                .findByInvitation_Id(data.invitation().getId())
                .orElseThrow();

        assertEquals(InvitationEmailOutboxStatus.QUEUED, persisted.getStatus());
        assertEquals(0, persisted.getAttemptCount());
        assertEquals("test-key-v1", persisted.getEncryptionKeyId());
        assertEquals(context, persisted.getEncryptionContext());
        assertArrayEquals(encryptedToken.nonce(), persisted.getEncryptionNonce());
        assertArrayEquals(encryptedToken.ciphertext(), persisted.getTokenCiphertext());
        assertFalse(new String(
                persisted.getTokenCiphertext(),
                StandardCharsets.UTF_8
        ).contains(data.rawToken()));
        assertEquals(
                data.rawToken(),
                encryptionService.decrypt(
                        persisted.getEncryptionContext(),
                        persisted.getEncryptionKeyId(),
                        persisted.getEncryptionNonce(),
                        persisted.getTokenCiphertext()
                )
        );
    }

    @Test
    void databaseAllowsOnlyOneOutboxRecordPerInvitation() {
        TestData data = createTestData();
        UUID firstOutboxId = UUID.randomUUID();
        InvitationEncryptionContext firstContext = new InvitationEncryptionContext(
                firstOutboxId,
                data.invitation().getId()
        );
        EncryptedInvitationToken firstToken = encryptionService().encrypt(
                firstContext,
                data.rawToken()
        );
        outboxRepository.save(InvitationEmailOutbox.queued(
                firstContext,
                data.invitation(),
                firstToken,
                Instant.now()
        ));
        entityManager.flush();

        UUID secondOutboxId = UUID.randomUUID();
        InvitationEncryptionContext secondContext = new InvitationEncryptionContext(
                secondOutboxId,
                data.invitation().getId()
        );
        EncryptedInvitationToken secondToken = encryptionService().encrypt(
                secondContext,
                data.rawToken()
        );
        assertConstraintViolation(
                "uq_invitation_email_outbox_invitation",
                () -> {
                    outboxRepository.save(InvitationEmailOutbox.queued(
                            secondContext,
                            data.invitation(),
                            secondToken,
                            Instant.now()
                    ));
                    entityManager.flush();
                }
        );
    }

    @Test
    void mismatchedInvitationContextIsRejectedBeforePersistence() {
        TestData data = createTestData();
        InvitationEncryptionContext context = new InvitationEncryptionContext(
                UUID.randomUUID(),
                UUID.randomUUID()
        );
        EncryptedInvitationToken encrypted = encryptionService().encrypt(context, data.rawToken());

        assertThrows(
                IllegalArgumentException.class,
                () -> InvitationEmailOutbox.queued(
                        context,
                        data.invitation(),
                        encrypted,
                        Instant.now()
                )
        );
        assertEquals(0L, entityManager.createQuery(
                        "select count(outbox) from InvitationEmailOutbox outbox",
                        Long.class
                )
                .getSingleResult());
    }

    @Test
    void databaseRejectsInvalidOutboxStatus() {
        TestData data = createTestData();

        assertConstraintViolation(
                "ck_invitation_email_outbox_status",
                () -> insertRawOutbox(
                        data,
                        "INVALID",
                        0,
                        "NULL",
                        "NULL",
                        VALID_CIPHERTEXT,
                        VALID_NONCE,
                        "'key-v1'"
                )
        );
    }

    @Test
    void databaseRejectsNegativeAttemptCount() {
        TestData data = createTestData();

        assertConstraintViolation(
                "ck_invitation_email_outbox_attempt_count",
                () -> insertRawOutbox(
                        data,
                        "QUEUED",
                        -1,
                        "NULL",
                        "NULL",
                        VALID_CIPHERTEXT,
                        VALID_NONCE,
                        "'key-v1'"
                )
        );
    }

    @Test
    void databaseRequiresLeaseForProcessingRows() {
        TestData data = createTestData();

        assertConstraintViolation(
                "ck_invitation_email_outbox_lease",
                () -> insertRawOutbox(
                        data,
                        "PROCESSING",
                        1,
                        "NULL",
                        "NULL",
                        VALID_CIPHERTEXT,
                        VALID_NONCE,
                        "'key-v1'"
                )
        );
    }

    @Test
    void databaseRejectsLeaseOnNonProcessingRows() {
        TestData data = createTestData();

        assertConstraintViolation(
                "ck_invitation_email_outbox_lease",
                () -> insertRawOutbox(
                        data,
                        "QUEUED",
                        0,
                        "CURRENT_TIMESTAMP + INTERVAL '5 minutes'",
                        "NULL",
                        VALID_CIPHERTEXT,
                        VALID_NONCE,
                        "'key-v1'"
                )
        );
    }

    @Test
    void databaseRejectsQueuedRowWithoutCiphertext() {
        TestData data = createTestData();

        assertConstraintViolation(
                "ck_invitation_email_outbox_token_material",
                () -> insertRawOutbox(
                        data,
                        "QUEUED",
                        0,
                        "NULL",
                        "NULL",
                        "NULL",
                        VALID_NONCE,
                        "'key-v1'"
                )
        );
    }

    @Test
    void databaseRejectsCiphertextShorterThanGcmTag() {
        TestData data = createTestData();

        assertConstraintViolation(
                "ck_invitation_email_outbox_token_material",
                () -> insertRawOutbox(
                        data,
                        "RETRY",
                        1,
                        "NULL",
                        "NULL",
                        "decode('aabb', 'hex')",
                        VALID_NONCE,
                        "'key-v1'"
                )
        );
    }

    @Test
    void databaseRejectsMalformedNonce() {
        TestData data = createTestData();

        assertConstraintViolation(
                "ck_invitation_email_outbox_token_material",
                () -> insertRawOutbox(
                        data,
                        "QUEUED",
                        0,
                        "NULL",
                        "NULL",
                        VALID_CIPHERTEXT,
                        "decode('00', 'hex')",
                        "'key-v1'"
                )
        );
    }

    @Test
    void databaseRejectsMissingNonceForUnsentRow() {
        TestData data = createTestData();

        assertConstraintViolation(
                "ck_invitation_email_outbox_token_material",
                () -> insertRawOutbox(
                        data,
                        "QUEUED",
                        0,
                        "NULL",
                        "NULL",
                        VALID_CIPHERTEXT,
                        "NULL",
                        "'key-v1'"
                )
        );
    }

    @Test
    void databaseRejectsBlankEncryptionKeyIdForUnsentRow() {
        TestData data = createTestData();

        assertConstraintViolation(
                "ck_invitation_email_outbox_token_material",
                () -> insertRawOutbox(
                        data,
                        "QUEUED",
                        0,
                        "NULL",
                        "NULL",
                        VALID_CIPHERTEXT,
                        VALID_NONCE,
                        "'   '"
                )
        );
    }

    @Test
    void databaseRejectsSentRowThatRetainsEncryptedMaterial() {
        TestData data = createTestData();

        assertConstraintViolation(
                "ck_invitation_email_outbox_token_material",
                () -> insertRawOutbox(
                        data,
                        "SENT",
                        1,
                        "NULL",
                        "'provider-message-id'",
                        VALID_CIPHERTEXT,
                        VALID_NONCE,
                        "'key-v1'"
                )
        );
    }

    @Test
    void databaseRejectsSentRowWithoutProviderMessageId() {
        TestData data = createTestData();

        assertConstraintViolation(
                "ck_invitation_email_outbox_token_material",
                () -> insertRawOutbox(
                        data,
                        "SENT",
                        1,
                        "NULL",
                        "NULL",
                        "NULL",
                        "NULL",
                        "NULL"
                )
        );
    }

    @Test
    void databaseAcceptsSentRowAfterEncryptedMaterialIsCleared() {
        TestData data = createTestData();
        insertRawOutbox(
                data,
                "SENT",
                1,
                "NULL",
                "'provider-message-id'",
                "NULL",
                "NULL",
                "NULL"
        );

        Number rowCount = (Number) entityManager.createNativeQuery("""
                        SELECT COUNT(*)
                        FROM invitation_email_outbox
                        WHERE invitation_id = :invitationId
                        """)
                .setParameter("invitationId", data.invitation().getId())
                .getSingleResult();
        assertEquals(1L, rowCount.longValue());
    }

    @Test
    void databaseAcceptsCancelledRowAfterEncryptedMaterialAndLeaseAreCleared() {
        TestData data = createTestData();
        insertRawOutbox(
                data,
                "CANCELLED",
                1,
                "NULL",
                "NULL",
                "NULL",
                "NULL",
                "NULL"
        );

        Number rowCount = (Number) entityManager.createNativeQuery("""
                        SELECT COUNT(*)
                        FROM invitation_email_outbox
                        WHERE invitation_id = :invitationId
                        """)
                .setParameter("invitationId", data.invitation().getId())
                .getSingleResult();
        assertEquals(1L, rowCount.longValue());
    }

    @Test
    void databaseAcceptsProcessingRowWithLeaseAndEncryptedMaterial() {
        TestData data = createTestData();
        insertRawOutbox(
                data,
                "PROCESSING",
                1,
                "CURRENT_TIMESTAMP + INTERVAL '5 minutes'",
                "NULL",
                VALID_CIPHERTEXT,
                VALID_NONCE,
                "'key-v1'"
        );

        Number rowCount = (Number) entityManager.createNativeQuery("""
                        SELECT COUNT(*)
                        FROM invitation_email_outbox
                        WHERE invitation_id = :invitationId
                        """)
                .setParameter("invitationId", data.invitation().getId())
                .getSingleResult();
        assertEquals(1L, rowCount.longValue());
    }

    @Test
    void keyUsageQueryFindsQueuedRecords() {
        assertKeyReferenceForStatus("QUEUED", "NULL");
    }

    @Test
    void keyUsageQueryFindsProcessingRecords() {
        assertKeyReferenceForStatus("PROCESSING", "CURRENT_TIMESTAMP + INTERVAL '5 minutes'");
    }

    @Test
    void keyUsageQueryFindsRetryRecords() {
        assertKeyReferenceForStatus("RETRY", "NULL");
    }

    @Test
    void keyUsageQueryFindsFailedRecordsBecauseTheyRetainEncryptedMaterial() {
        assertKeyReferenceForStatus("FAILED", "NULL");
    }

    @Test
    void keyUsageQueryDoesNotFindSentRecordsAfterEncryptedMaterialIsCleared() {
        TestData data = createTestData();
        insertRawOutbox(
                data,
                "SENT",
                1,
                "NULL",
                "'provider-message-id'",
                "NULL",
                "NULL",
                "NULL"
        );

        assertFalse(outboxRepository.existsByEncryptionKeyIdAndStatusInAndTokenCiphertextIsNotNull(
                "key-v1",
                TOKEN_RETAINING_STATUSES
        ));
    }

    @Test
    void keyUsageQueryReturnsFalseWhenNoRecordReferencesKey() {
        assertFalse(outboxRepository.existsByEncryptionKeyIdAndStatusInAndTokenCiphertextIsNotNull(
                "unused-key-v1",
                TOKEN_RETAINING_STATUSES
        ));
    }

    @Test
    void keyUsageQueryFindsKeyReferencedByMultipleRecords() {
        TestData first = createTestData();
        TestData second = createTestData();
        insertRawOutbox(first, "QUEUED", 0, "NULL", "NULL", VALID_CIPHERTEXT,
                VALID_NONCE, "'shared-key-v1'");
        insertRawOutbox(second, "RETRY", 1, "NULL", "NULL", VALID_CIPHERTEXT,
                VALID_NONCE, "'shared-key-v1'");

        assertTrue(outboxRepository.existsByEncryptionKeyIdAndStatusInAndTokenCiphertextIsNotNull(
                "shared-key-v1",
                TOKEN_RETAINING_STATUSES
        ));
    }

    private void assertKeyReferenceForStatus(String status, String leaseExpiresAtSql) {
        TestData data = createTestData();
        insertRawOutbox(
                data,
                status,
                0,
                leaseExpiresAtSql,
                "NULL",
                VALID_CIPHERTEXT,
                VALID_NONCE,
                "'retiring-key-v1'"
        );

        assertTrue(outboxRepository.existsByEncryptionKeyIdAndStatusInAndTokenCiphertextIsNotNull(
                "retiring-key-v1",
                TOKEN_RETAINING_STATUSES
        ));
    }

    private TestData createTestData() {
        User inviter = BeanUtils.instantiateClass(User.class);
        ReflectionTestUtils.setField(inviter, "email", "outbox-" + UUID.randomUUID() + "@example.com");
        ReflectionTestUtils.setField(inviter, "passwordHash", "test-password-hash");
        Organization organization = BeanUtils.instantiateClass(Organization.class);
        ReflectionTestUtils.setField(organization, "name", "Outbox Test Organization");
        ReflectionTestUtils.setField(organization, "slug", "outbox-" + UUID.randomUUID());
        ReflectionTestUtils.setField(organization, "status", OrganizationStatus.ACTIVE);
        entityManager.persist(inviter);
        entityManager.persist(organization);
        entityManager.flush();

        OrganizationInvitationTokenService.GeneratedToken generatedToken =
                new OrganizationInvitationTokenService().generate();
        OrganizationInvitation invitation = OrganizationInvitation.create(
                organization,
                inviter,
                "invitee@example.com",
                generatedToken.tokenHash(),
                Instant.now().plusSeconds(7 * 24 * 60 * 60)
        );
        entityManager.persist(invitation);
        entityManager.flush();
        return new TestData(invitation, generatedToken.rawToken());
    }

    private InvitationTokenEncryptionService encryptionService() {
        InvitationEncryptionProperties properties = new InvitationEncryptionProperties();
        properties.setActiveKeyId("test-key-v1");
        properties.setActiveKeyBase64(Base64.getEncoder().encodeToString(new byte[32]));
        return new InvitationTokenEncryptionService(properties);
    }

    private void insertRawOutbox(
            TestData data,
            String status,
            int attemptCount,
            String leaseExpiresAtSql,
            String providerMessageIdSql,
            String ciphertextSql,
            String nonceSql,
            String keyIdSql
    ) {
        String sql = """
                INSERT INTO invitation_email_outbox (
                    id,
                    invitation_id,
                    status,
                    attempt_count,
                    next_attempt_at,
                    lease_expires_at,
                    provider_message_id,
                    token_ciphertext,
                    encryption_nonce,
                    encryption_key_id
                ) VALUES (
                    :id,
                    :invitationId,
                    :status,
                    :attemptCount,
                    CURRENT_TIMESTAMP,
                    %s,
                    %s,
                    %s,
                    %s,
                    %s
                )
                """.formatted(
                leaseExpiresAtSql,
                providerMessageIdSql,
                ciphertextSql,
                nonceSql,
                keyIdSql
        );
        entityManager.createNativeQuery(sql)
                .setParameter("id", UUID.randomUUID())
                .setParameter("invitationId", data.invitation().getId())
                .setParameter("status", status)
                .setParameter("attemptCount", attemptCount)
                .executeUpdate();
    }

    private void assertConstraintViolation(String expectedConstraint, Executable operation) {
        ConstraintViolationException exception = assertThrows(
                ConstraintViolationException.class,
                operation
        );
        assertEquals(expectedConstraint, exception.getConstraintName());
    }

    private record TestData(OrganizationInvitation invitation, String rawToken) {
    }

    private static final String VALID_CIPHERTEXT = "decode(repeat('ab', 16), 'hex')";
    private static final String VALID_NONCE = "decode('00112233445566778899aabb', 'hex')";
    private static final Set<InvitationEmailOutboxStatus> TOKEN_RETAINING_STATUSES =
            Set.of(
                    InvitationEmailOutboxStatus.QUEUED,
                    InvitationEmailOutboxStatus.PROCESSING,
                    InvitationEmailOutboxStatus.RETRY,
                    InvitationEmailOutboxStatus.FAILED
            );
}
