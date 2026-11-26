package com.teamos.auth.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.teamos.auth.dto.RegistrationRequest;
import com.teamos.config.PostgreSqlTestContainerConfiguration;
import com.teamos.membership.entity.MembershipRole;
import com.teamos.membership.entity.MembershipStatus;
import com.teamos.membership.repository.MembershipRepository;
import com.teamos.organization.entity.OrganizationStatus;
import com.teamos.organization.repository.OrganizationRepository;
import com.teamos.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.Locale;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@Import(PostgreSqlTestContainerConfiguration.class)
class RegistrationControllerIntegrationTest {

    private static final String PASSWORD = "correct horse battery staple";

    private final WebApplicationContext applicationContext;
    private final ObjectMapper objectMapper;
    private final UserRepository userRepository;
    private final OrganizationRepository organizationRepository;
    private final MembershipRepository membershipRepository;
    private final PasswordEncoder passwordEncoder;

    private MockMvc mockMvc;

    @Autowired
    RegistrationControllerIntegrationTest(
            WebApplicationContext applicationContext,
            ObjectMapper objectMapper,
            UserRepository userRepository,
            OrganizationRepository organizationRepository,
            MembershipRepository membershipRepository,
            PasswordEncoder passwordEncoder
    ) {
        this.applicationContext = applicationContext;
        this.objectMapper = objectMapper;
        this.userRepository = userRepository;
        this.organizationRepository = organizationRepository;
        this.membershipRepository = membershipRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(applicationContext)
                .apply(springSecurity())
                .build();
    }

    @Test
    void registrationCreatesCanonicalOwnerAndRequiresSeparateLogin() throws Exception {
        String email = "  Registration-" + UUID.randomUUID() + "@Example.com  ";
        String normalizedEmail = email.strip().toLowerCase(Locale.ROOT);
        String slug = "  Team-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT) + "  ";
        String normalizedSlug = slug.strip().toLowerCase(Locale.ROOT);
        CsrfState csrf = getCsrfState();

        MvcResult registration = postRegistration(
                request(email, slug, PASSWORD),
                csrf
        ).andExpect(status().isCreated())
                .andExpect(jsonPath("$.user.email").value(normalizedEmail))
                .andExpect(jsonPath("$.organization.name").value("Acme Team"))
                .andExpect(jsonPath("$.organization.slug").value(normalizedSlug))
                .andExpect(jsonPath("$.membership.role").value("OWNER"))
                .andExpect(jsonPath("$.membership.status").value("ACTIVE"))
                .andReturn();

        String responseBody = registration.getResponse().getContentAsString();
        assertFalse(responseBody.contains("passwordHash"));
        assertFalse(responseBody.contains(PASSWORD));

        var user = userRepository.findByEmailIgnoreCase(normalizedEmail).orElseThrow();
        var organization = organizationRepository.findBySlug(normalizedSlug).orElseThrow();
        var membership = membershipRepository.findByUserIdAndOrganizationId(
                user.getId(),
                organization.getId()
        ).orElseThrow();
        var credentials = userRepository.findCredentialsByEmail(normalizedEmail).orElseThrow();

        assertTrue(passwordEncoder.matches(PASSWORD, credentials.getPasswordHash()));
        assertNotEquals(PASSWORD, credentials.getPasswordHash());
        assertEquals(OrganizationStatus.ACTIVE, organization.getStatus());
        assertEquals(MembershipRole.OWNER, membership.getRole());
        assertEquals(MembershipStatus.ACTIVE, membership.getStatus());

        MockHttpSession registrationSession =
                (MockHttpSession) registration.getRequest().getSession(false);
        assertNotNull(registrationSession);
        mockMvc.perform(get("/api/v1/auth/me").session(registrationSession))
                .andExpect(status().isUnauthorized());

        String loginJson = objectMapper.writeValueAsString(
                new LoginPayload(normalizedEmail, PASSWORD)
        );
        mockMvc.perform(post("/api/v1/auth/login")
                        .session(csrf.session())
                        .header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(normalizedEmail));
    }

    @Test
    void duplicateEmailAndCanonicalSlugReturnConflictWithoutPartialWrites() throws Exception {
        String email = "duplicate-" + UUID.randomUUID() + "@example.com";
        String slug = "duplicate-" + UUID.randomUUID().toString().substring(0, 8);
        CsrfState csrf = getCsrfState();

        postRegistration(request(email, slug, PASSWORD), csrf)
                .andExpect(status().isCreated());

        String secondSlug = "other-" + UUID.randomUUID().toString().substring(0, 8);
        postRegistration(request(email.toUpperCase(Locale.ROOT), secondSlug, PASSWORD), csrf)
                .andExpect(status().isConflict());
        assertFalse(organizationRepository.existsBySlug(secondSlug));

        String secondEmail = "other-" + UUID.randomUUID() + "@example.com";
        postRegistration(
                request(secondEmail, slug.toUpperCase(Locale.ROOT), PASSWORD),
                csrf
        ).andExpect(status().isConflict());
        assertFalse(userRepository.existsByEmailIgnoreCase(secondEmail));
        assertTrue(organizationRepository.existsBySlug(slug));
    }

    @Test
    void rejectsInvalidRequestAndStillRequiresCsrf() throws Exception {
        RegistrationRequest invalidSlug = request(
                "invalid-" + UUID.randomUUID() + "@example.com",
                "bad--slug",
                PASSWORD
        );
        CsrfState csrf = getCsrfState();

        postRegistration(invalidSlug, csrf)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Organization slug is invalid"));

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                request(
                                        "csrf-" + UUID.randomUUID() + "@example.com",
                                        "csrf-test-" + UUID.randomUUID().toString().substring(0, 8),
                                        PASSWORD
                                )
                        )))
                .andExpect(status().isForbidden());
    }

    @Test
    void rejectsPasswordsExceedingBcryptByteLimit() throws Exception {
        String email = "long-password-" + UUID.randomUUID() + "@example.com";
        String slug = "long-password-" + UUID.randomUUID().toString().substring(0, 8);
        String oversizedUtf8Password = "\uD83D\uDE00".repeat(19);

        postRegistration(
                request(email, slug, oversizedUtf8Password),
                getCsrfState()
        ).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Password must not exceed 72 UTF-8 bytes"));

        assertFalse(userRepository.existsByEmailIgnoreCase(email));
        assertFalse(organizationRepository.existsBySlug(slug));
    }

    private ResultActions postRegistration(
            RegistrationRequest request,
            CsrfState csrf
    ) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/register")
                        .session(csrf.session())
                        .header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)));
    }

    private CsrfState getCsrfState() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/auth/csrf"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode response = objectMapper.readTree(result.getResponse().getContentAsString());
        MockHttpSession session = (MockHttpSession) result.getRequest().getSession(false);
        assertNotNull(session);
        return new CsrfState(
                response.get("token").asText(),
                response.get("headerName").asText(),
                session
        );
    }

    private static RegistrationRequest request(String email, String slug, String password) {
        return new RegistrationRequest(email, password, "  Acme Team  ", slug);
    }

    private record LoginPayload(String email, String password) {
    }

    private record CsrfState(String token, String headerName, MockHttpSession session) {
    }
}
