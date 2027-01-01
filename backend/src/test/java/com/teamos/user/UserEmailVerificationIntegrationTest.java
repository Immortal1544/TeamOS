package com.teamos.user;

import com.teamos.auth.dto.RegistrationRequest;
import com.teamos.auth.dto.RegistrationResponse;
import com.teamos.auth.service.AccountRegistrationService;
import com.teamos.config.PostgreSqlTestContainerConfiguration;
import com.teamos.user.entity.EmailVerificationSource;
import com.teamos.user.entity.User;
import com.teamos.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

@SpringBootTest
@Import(PostgreSqlTestContainerConfiguration.class)
class UserEmailVerificationIntegrationTest {

    @Autowired
    private AccountRegistrationService accountRegistrationService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void publicRegistrationCreatesAnUnverifiedAccount() {
        User user = userRepository.findById(register().user().id()).orElseThrow();

        assertNull(user.getEmailVerifiedAt());
        assertNull(user.getEmailVerificationSource());
    }

    @Test
    void flushingAStaleUserEntityDoesNotEraseVerification() {
        UUID userId = register().user().id();
        Instant verifiedAt = Instant.parse("2026-01-01T00:00:00Z");
        TransactionTemplate outer = new TransactionTemplate(transactionManager);
        TransactionTemplate separate = new TransactionTemplate(transactionManager);
        separate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        outer.executeWithoutResult(status -> {
            // Loaded before verification, as a concurrent password change would be.
            User stale = userRepository.findById(userId).orElseThrow();
            separate.executeWithoutResult(inner -> userRepository.markEmailVerifiedIfUnverified(
                    userId, verifiedAt, EmailVerificationSource.INVITATION, verifiedAt));
            stale.changePasswordHash("changed-hash");
        });

        User user = userRepository.findById(userId).orElseThrow();
        assertEquals(verifiedAt, user.getEmailVerifiedAt());
        assertEquals(EmailVerificationSource.INVITATION, user.getEmailVerificationSource());
        assertEquals(
                "changed-hash",
                userRepository.findCredentialsById(userId).orElseThrow().getPasswordHash()
        );
    }

    private RegistrationResponse register() {
        String suffix = UUID.randomUUID().toString();
        return accountRegistrationService.register(new RegistrationRequest(
                "verification-" + suffix + "@example.com",
                "correct horse battery staple",
                "Verification " + suffix,
                "verification-" + suffix
        ));
    }
}
