package com.teamos.membership.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.teamos.config.PostgreSqlTestContainerConfiguration;
import com.teamos.membership.dto.InvitationPreviewRequest;
import com.teamos.membership.entity.OrganizationInvitation;
import com.teamos.membership.entity.OrganizationInvitationStatus;
import com.teamos.membership.service.OrganizationInvitationTokenService;
import com.teamos.organization.entity.Organization;
import com.teamos.organization.entity.OrganizationStatus;
import com.teamos.user.entity.User;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@Import(PostgreSqlTestContainerConfiguration.class)
@TestPropertySource(properties = {
        "teamos.invitations.encryption.active-key-id=test-key-v1",
        "teamos.invitations.encryption.active-key-base64=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
})
class InvitationPreviewControllerIntegrationTest {

    private static final String PREVIEW_PATH = "/api/v1/invitations/preview";
    private final WebApplicationContext applicationContext;
    private final ObjectMapper objectMapper;
    private final EntityManager entityManager;
    private final PlatformTransactionManager transactionManager;
    private final OrganizationInvitationTokenService tokenService;
    private final List<Fixture> fixtures = new ArrayList<>();
    private MockMvc mockMvc;

    @Autowired
    InvitationPreviewControllerIntegrationTest(
            WebApplicationContext applicationContext,
            ObjectMapper objectMapper,
            EntityManager entityManager,
            PlatformTransactionManager transactionManager,
            OrganizationInvitationTokenService tokenService
    ) {
        this.applicationContext = applicationContext;
        this.objectMapper = objectMapper;
        this.entityManager = entityManager;
        this.transactionManager = transactionManager;
        this.tokenService = tokenService;
    }

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(applicationContext)
                .apply(springSecurity())
                .build();
    }

    @AfterEach
    void removeFixtures() {
        inTransaction(() -> {
            for (Fixture fixture : List.copyOf(fixtures)) {
                entityManager.createQuery("""
                                delete from OrganizationInvitation invitation
                                where invitation.id = :id
                                """)
                        .setParameter("id", fixture.invitationId())
                        .executeUpdate();
                entityManager.createQuery("""
                                delete from Organization organization
                                where organization.id = :id
                                """)
                        .setParameter("id", fixture.organizationId())
                        .executeUpdate();
                entityManager.createQuery("delete from User u where u.id = :id")
                        .setParameter("id", fixture.inviterId())
                        .executeUpdate();
            }
            return null;
        });
        fixtures.clear();
    }

    @Test
    void validPendingInvitationReturnsOnlyMinimalPreview() throws Exception {
        Fixture fixture = createFixture(
                OrganizationInvitationStatus.PENDING,
                OrganizationStatus.ACTIVE,
                Instant.now().plusSeconds(3600)
        );

        String responseBody = mockMvc.perform(previewRequest(fixture.rawToken()).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.organizationName").value(fixture.organizationName()))
                .andExpect(jsonPath("$.role").value("MEMBER"))
                .andExpect(jsonPath("$.expiresAt").exists())
                .andReturn()
                .getResponse()
                .getContentAsString();

        JsonNode response = objectMapper.readTree(responseBody);
        assertEquals(3, response.size());
        assertEquals(fixture.expiresAt().toString(), response.get("expiresAt").asText());
        assertFalse(responseBody.contains(fixture.rawToken()));
        assertFalse(responseBody.contains(fixture.tokenHash()));
        assertFalse(responseBody.contains(fixture.recipientEmail()));
        assertFalse(responseBody.contains(fixture.invitationId().toString()));
        assertFalse(responseBody.contains(fixture.organizationId().toString()));
        assertFalse(responseBody.contains(fixture.inviterId().toString()));
        assertFalse(responseBody.toLowerCase().contains("outbox"));
        assertFalse(responseBody.toLowerCase().contains("delivery"));
    }

    @Test
    void unknownAndMalformedTokensReturnSameGenericUnavailableResponse() throws Exception {
        assertUnavailable("x".repeat(43));
        assertUnavailable("malformed-token");
    }

    @Test
    void expiredRevokedAcceptedAndInactiveOrganizationInvitationsAreUnavailable()
            throws Exception {
        assertUnavailable(createFixture(
                OrganizationInvitationStatus.PENDING,
                OrganizationStatus.ACTIVE,
                Instant.now().minusSeconds(1)
        ).rawToken());
        assertUnavailable(createFixture(
                OrganizationInvitationStatus.REVOKED,
                OrganizationStatus.ACTIVE,
                Instant.now().plusSeconds(3600)
        ).rawToken());
        assertUnavailable(createFixture(
                OrganizationInvitationStatus.ACCEPTED,
                OrganizationStatus.ACTIVE,
                Instant.now().plusSeconds(3600)
        ).rawToken());
        assertUnavailable(createFixture(
                OrganizationInvitationStatus.PENDING,
                OrganizationStatus.SUSPENDED,
                Instant.now().plusSeconds(3600)
        ).rawToken());
    }

    @Test
    void previewIsPublicButStillRequiresCsrf() throws Exception {
        Fixture fixture = createFixture(
                OrganizationInvitationStatus.PENDING,
                OrganizationStatus.ACTIVE,
                Instant.now().plusSeconds(3600)
        );

        mockMvc.perform(previewRequest(fixture.rawToken()).with(csrf()))
                .andExpect(status().isOk());

        mockMvc.perform(previewRequest(fixture.rawToken()))
                .andExpect(status().isForbidden());
    }

    @Test
    void missingBodyAndNullTokenReturnTheGenericUnavailableResponse() throws Exception {
        String missingBodyResponse = mockMvc.perform(post(PREVIEW_PATH).with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Resource not found"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String nullTokenResponse = mockMvc.perform(previewRequest(null).with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Resource not found"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertEquals(
                objectMapper.readTree(missingBodyResponse),
                objectMapper.readTree(nullTokenResponse)
        );
    }

    @Test
    void malformedJsonReturnsSafeBadRequestWithoutEchoingRequestContent() throws Exception {
        String rawToken = "sensitive-preview-token";
        String malformedRequestBody = "{\"token\":\"" + rawToken + "\"";

        String responseBody = mockMvc.perform(post(PREVIEW_PATH)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(malformedRequestBody))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Malformed request body"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertFalse(responseBody.contains(malformedRequestBody));
        assertFalse(responseBody.contains(rawToken));
        assertFalse(responseBody.toLowerCase().contains("stacktrace"));
        assertFalse(responseBody.toLowerCase().contains("exception"));
    }

    @Test
    void requestRepresentationAndUnavailableErrorDoNotExposeTokenMaterial() throws Exception {
        Fixture fixture = createFixture(
                OrganizationInvitationStatus.REVOKED,
                OrganizationStatus.ACTIVE,
                Instant.now().plusSeconds(3600)
        );

        String responseBody = mockMvc.perform(previewRequest(fixture.rawToken()).with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Resource not found"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertFalse(responseBody.contains(fixture.rawToken()));
        assertFalse(responseBody.contains(fixture.tokenHash()));
        assertTrue(new InvitationPreviewRequest(fixture.rawToken())
                .toString().contains("<redacted>"));
        assertFalse(new InvitationPreviewRequest(fixture.rawToken())
                .toString().contains(fixture.rawToken()));
    }

    private void assertUnavailable(String token) throws Exception {
        String responseBody = mockMvc.perform(previewRequest(token).with(csrf()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Resource not found"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertFalse(responseBody.contains(token));
    }

    private MockHttpServletRequestBuilder previewRequest(String token) throws Exception {
        return post(PREVIEW_PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(
                        new InvitationPreviewRequest(token)
                ));
    }

    private Fixture createFixture(
            OrganizationInvitationStatus status,
            OrganizationStatus organizationStatus,
            Instant expiresAt
    ) {
        Instant persistedExpiresAt = expiresAt.truncatedTo(ChronoUnit.MICROS);
        Fixture fixture = inTransaction(() -> {
            String suffix = UUID.randomUUID().toString();
            User inviter = User.createForRegistration(
                    "preview-inviter-" + suffix + "@example.com",
                    "test-password-hash"
            );
            Organization organization = Organization.createActive(
                    "Preview organization " + suffix,
                    "preview-" + suffix
            );
            if (organizationStatus != OrganizationStatus.ACTIVE) {
                org.springframework.test.util.ReflectionTestUtils.setField(
                        organization,
                        "status",
                        organizationStatus
                );
            }
            entityManager.persist(inviter);
            entityManager.persist(organization);
            entityManager.flush();

            OrganizationInvitationTokenService.GeneratedToken generatedToken =
                    tokenService.generate();
            String recipientEmail = "preview-recipient-" + suffix + "@example.com";
            OrganizationInvitation invitation = OrganizationInvitation.create(
                    organization,
                    inviter,
                    recipientEmail,
                    generatedToken.tokenHash(),
                    persistedExpiresAt
            );
            if (status == OrganizationInvitationStatus.REVOKED) {
                invitation.revoke(Instant.now());
            } else if (status == OrganizationInvitationStatus.ACCEPTED) {
                invitation.accept(Instant.now());
            }
            entityManager.persist(invitation);
            entityManager.flush();
            return new Fixture(
                    invitation.getId(),
                    organization.getId(),
                    inviter.getId(),
                    organization.getName(),
                    recipientEmail,
                    generatedToken.rawToken(),
                    generatedToken.tokenHash(),
                    persistedExpiresAt
            );
        });
        fixtures.add(fixture);
        return fixture;
    }

    private <T> T inTransaction(java.util.function.Supplier<T> action) {
        return new TransactionTemplate(transactionManager)
                .execute(status -> action.get());
    }

    private record Fixture(
            UUID invitationId,
            UUID organizationId,
            UUID inviterId,
            String organizationName,
            String recipientEmail,
            String rawToken,
            String tokenHash,
            Instant expiresAt
    ) {
    }
}
