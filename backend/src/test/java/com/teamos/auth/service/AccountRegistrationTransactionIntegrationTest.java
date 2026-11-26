package com.teamos.auth.service;

import com.teamos.auth.dto.RegistrationRequest;
import com.teamos.config.PostgreSqlTestContainerConfiguration;
import com.teamos.membership.service.MembershipService;
import com.teamos.organization.repository.OrganizationRepository;
import com.teamos.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@SpringBootTest
@Import(PostgreSqlTestContainerConfiguration.class)
class AccountRegistrationTransactionIntegrationTest {

    private final AccountRegistrationService registrationService;
    private final UserRepository userRepository;
    private final OrganizationRepository organizationRepository;

    @MockitoBean
    private MembershipService membershipService;

    @Autowired
    AccountRegistrationTransactionIntegrationTest(
            AccountRegistrationService registrationService,
            UserRepository userRepository,
            OrganizationRepository organizationRepository
    ) {
        this.registrationService = registrationService;
        this.userRepository = userRepository;
        this.organizationRepository = organizationRepository;
    }

    @Test
    void rollsBackUserAndOrganizationWhenMembershipCreationFails() {
        String email = "rollback-" + UUID.randomUUID() + "@example.com";
        String slug = "rollback-" + UUID.randomUUID().toString().substring(0, 8);
        when(membershipService.createOwner(any(), any()))
                .thenThrow(new IllegalStateException("simulated membership failure"));

        assertThrows(
                IllegalStateException.class,
                () -> registrationService.register(
                        new RegistrationRequest(
                                email,
                                "correct horse battery staple",
                                "Rollback Team",
                                slug
                        )
                )
        );

        assertFalse(userRepository.existsByEmailIgnoreCase(email));
        assertFalse(organizationRepository.existsBySlug(slug));
    }
}
