package com.teamos.auth.service;

import com.teamos.auth.dto.RegistrationRequest;
import com.teamos.auth.dto.RegistrationResponse;
import com.teamos.auth.entity.EmailVerification;
import com.teamos.auth.entity.EmailVerificationIssueReason;
import com.teamos.auth.repository.EmailVerificationRepository;
import com.teamos.common.crypto.AesGcmKeyRing;
import com.teamos.config.PostgreSqlTestContainerConfiguration;
import com.teamos.membership.entity.Membership;
import com.teamos.membership.entity.OrganizationInvitation;
import com.teamos.membership.service.OrganizationInvitationAcceptanceService;
import com.teamos.membership.service.OrganizationInvitationTokenService;
import com.teamos.organization.entity.Organization;
import com.teamos.security.TeamOsPrincipal;
import com.teamos.user.entity.User;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

@SpringBootTest
@Import(PostgreSqlTestContainerConfiguration.class)
@TestPropertySource(properties = {
        "teamos.email-verification.enabled=false",
        "teamos.invitations.encryption.active-key-id=",
        "teamos.invitations.encryption.active-key-base64="
})
class EmailVerificationDisabledIntegrationTest {

    @Autowired
    private AccountRegistrationService registrationService;
    @Autowired
    private OrganizationInvitationAcceptanceService acceptanceService;
    @Autowired
    private OrganizationInvitationTokenService invitationTokenService;
    @Autowired
    private EmailVerificationRepository verificationRepository;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void registrationWorksWithoutKeysAndCreatesNoVerificationRow() {
        RegistrationResponse response = register();

        assertEquals(0, jdbcTemplate.queryForObject(
                "SELECT count(*) FROM email_verifications WHERE user_id = ?",
                Integer.class,
                response.user().id()
        ));
    }

    @Test
    void invitationAcceptanceStillInvalidatesRowsLeftFromWhenIssuanceWasEnabled() {
        RegistrationResponse invitee = register();
        UUID userId = invitee.user().id();
        String invitationToken = new TransactionTemplate(transactionManager).execute(status -> {
            User user = entityManager.find(User.class, userId);
            verificationRepository.save(EmailVerification.queued(
                    UUID.randomUUID(),
                    user,
                    EmailVerificationIssueReason.REGISTRATION,
                    invitationTokenService.generate().tokenHash(),
                    new AesGcmKeyRing.Sealed("test-key-v1", new byte[12], new byte[16]),
                    Instant.now(),
                    Instant.now().plusSeconds(86_400)
            ));
            String suffix = UUID.randomUUID().toString();
            User owner = User.createForRegistration(
                    "owner-" + suffix + "@example.com", "test-hash");
            Organization organization = Organization.createActive(
                    "Disabled " + suffix, "disabled-" + suffix);
            entityManager.persist(owner);
            entityManager.persist(organization);
            entityManager.persist(Membership.createOwner(owner, organization));
            OrganizationInvitationTokenService.GeneratedToken token =
                    invitationTokenService.generate();
            entityManager.persist(OrganizationInvitation.create(
                    organization,
                    owner,
                    user.getEmail(),
                    token.tokenHash(),
                    Instant.now().plusSeconds(3600).truncatedTo(ChronoUnit.MICROS)
            ));
            return token.rawToken();
        });
        TeamOsPrincipal principal = new TeamOsPrincipal(userId, invitee.user().email(), null);
        SecurityContextHolder.getContext().setAuthentication(
                UsernamePasswordAuthenticationToken.authenticated(
                        principal, null, principal.getAuthorities()));

        acceptanceService.accept(invitationToken);

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT * FROM email_verifications WHERE user_id = ?", userId);
        assertEquals("CANCELLED", row.get("status"));
        assertNotNull(row.get("invalidated_at"));
        assertNull(row.get("token_ciphertext"));
    }

    private RegistrationResponse register() {
        String suffix = UUID.randomUUID().toString().substring(0, 12);
        return registrationService.register(new RegistrationRequest(
                "disabled-" + suffix + "@example.com",
                "correct horse battery staple",
                "Disabled Team",
                "disabled-" + suffix
        ));
    }
}
