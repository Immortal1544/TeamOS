package com.teamos.auth.service;

import com.teamos.auth.dto.RegistrationRequest;
import com.teamos.auth.exception.RegistrationConflictException;
import com.teamos.config.PostgreSqlTestContainerConfiguration;
import com.teamos.membership.entity.MembershipRole;
import com.teamos.membership.entity.MembershipStatus;
import com.teamos.membership.repository.MembershipRepository;
import com.teamos.membership.service.MembershipAuthorizationService;
import com.teamos.membership.service.MembershipService;
import com.teamos.organization.entity.Organization;
import com.teamos.organization.repository.OrganizationRepository;
import com.teamos.organization.service.OrganizationService;
import com.teamos.user.entity.User;
import com.teamos.user.repository.UserRepository;
import com.teamos.user.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@SpringBootTest
@Import(PostgreSqlTestContainerConfiguration.class)
class ConcurrentRegistrationIntegrationTest {

    private static final String PASSWORD = "correct horse battery staple";

    private final AccountRegistrationService registrationService;
    private final UserRepository userRepository;
    private final OrganizationRepository organizationRepository;
    private final MembershipRepository membershipRepository;

    @MockitoBean
    private UserService userService;

    @MockitoBean
    private OrganizationService organizationService;

    private String email;
    private String slug;
    private CountDownLatch emailChecks;
    private CountDownLatch slugChecks;

    @Autowired
    ConcurrentRegistrationIntegrationTest(
            AccountRegistrationService registrationService,
            UserRepository userRepository,
            OrganizationRepository organizationRepository,
            MembershipRepository membershipRepository
    ) {
        this.registrationService = registrationService;
        this.userRepository = userRepository;
        this.organizationRepository = organizationRepository;
        this.membershipRepository = membershipRepository;
    }

    @BeforeEach
    void synchronizeUniquenessPrechecks() {
        email = "concurrent-" + UUID.randomUUID() + "@example.com";
        slug = "concurrent-" + UUID.randomUUID().toString().substring(0, 8);
        emailChecks = new CountDownLatch(2);
        slugChecks = new CountDownLatch(2);

        UserService userPersistence = new UserService(userRepository);
        OrganizationService organizationPersistence =
                new OrganizationService(
                        organizationRepository,
                        mock(MembershipService.class),
                        mock(MembershipAuthorizationService.class)
                );

        doAnswer(invocation -> {
            String requestedEmail = invocation.getArgument(0);
            boolean exists = userPersistence.existsByEmail(requestedEmail);
            awaitBoth(emailChecks);
            return exists;
        }).when(userService).existsByEmail(anyString());
        when(userService.createForRegistration(anyString(), anyString()))
                .thenAnswer(invocation -> userPersistence.createForRegistration(
                        invocation.getArgument(0),
                        invocation.getArgument(1)
                ));

        doAnswer(invocation -> {
            String requestedSlug = invocation.getArgument(0);
            boolean exists = organizationPersistence.existsBySlug(requestedSlug);
            awaitBoth(slugChecks);
            return exists;
        }).when(organizationService).existsBySlug(anyString());
        when(organizationService.createActive(anyString(), anyString()))
                .thenAnswer(invocation -> organizationPersistence.createActive(
                        invocation.getArgument(0),
                        invocation.getArgument(1)
                ));
    }

    @Test
    void concurrentRegistrationsCreateOnlyOneCompleteOnboarding() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> first = executor.submit(this::registerSuccessfully);
            Future<Boolean> second = executor.submit(this::registerSuccessfully);

            boolean firstSucceeded = first.get(30, TimeUnit.SECONDS);
            boolean secondSucceeded = second.get(30, TimeUnit.SECONDS);

            assertTrue(firstSucceeded ^ secondSucceeded);
            assertTrue(userRepository.findByEmailIgnoreCase(email).isPresent());
            Organization organization = organizationRepository.findBySlug(slug).orElseThrow();
            User user = userRepository.findByEmailIgnoreCase(email).orElseThrow();
            assertEquals(
                    1,
                    membershipRepository.findByUserId(user.getId()).size()
            );
            var membership = membershipRepository.findByUserIdAndOrganizationId(
                    user.getId(),
                    organization.getId()
            ).orElseThrow();
            assertEquals(MembershipRole.OWNER, membership.getRole());
            assertEquals(MembershipStatus.ACTIVE, membership.getStatus());
        } finally {
            executor.shutdownNow();
        }
    }

    private boolean registerSuccessfully() {
        try {
            registrationService.register(
                    new RegistrationRequest(email, PASSWORD, "Concurrent Team", slug)
            );
            return true;
        } catch (RegistrationConflictException exception) {
            return false;
        }
    }

    private static void awaitBoth(CountDownLatch latch) throws InterruptedException {
        latch.countDown();
        if (!latch.await(20, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Concurrent registration prechecks did not synchronize");
        }
    }
}
