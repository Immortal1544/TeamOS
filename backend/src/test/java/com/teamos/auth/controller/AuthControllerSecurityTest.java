package com.teamos.auth.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.teamos.config.PostgreSqlTestContainerConfiguration;
import com.teamos.security.TeamOsPrincipal;
import com.teamos.user.entity.User;
import com.teamos.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "teamos.security.cors.allowed-origin=http://localhost:5173")
@Import(PostgreSqlTestContainerConfiguration.class)
@Transactional
class AuthControllerSecurityTest {

    private static final String PASSWORD = "correct horse battery staple";

    private final WebApplicationContext applicationContext;
    private final EntityManager entityManager;
    private final PasswordEncoder passwordEncoder;
    private final UserRepository userRepository;
    private final ObjectMapper objectMapper;

    private MockMvc mockMvc;
    private User user;

    @Autowired
    AuthControllerSecurityTest(
            WebApplicationContext applicationContext,
            EntityManager entityManager,
            PasswordEncoder passwordEncoder,
            ObjectMapper objectMapper,
            UserRepository userRepository
    ) {
        this.applicationContext = applicationContext;
        this.entityManager = entityManager;
        this.passwordEncoder = passwordEncoder;
        this.objectMapper = objectMapper;
        this.userRepository = userRepository;
    }

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(applicationContext)
                .apply(springSecurity())
                .build();
        user = BeanUtils.instantiateClass(User.class);
        ReflectionTestUtils.setField(user, "email", "auth-" + UUID.randomUUID() + "@example.com");
        ReflectionTestUtils.setField(user, "passwordHash", passwordEncoder.encode(PASSWORD));
        entityManager.persist(user);
        entityManager.flush();
    }

    @Test
    void healthEndpointRemainsPublic() throws Exception {
        mockMvc.perform(get("/api/v1/health"))
                .andExpect(status().isOk());
    }

    @Test
    void currentUserRequiresAuthentication() throws Exception {
        mockMvc.perform(get("/api/v1/auth/me"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void loginCreatesSessionWithServerDerivedUserIdAndErasesPasswordHash() throws Exception {
        CsrfState csrf = getCsrfState();
        String oldSessionId = csrf.session().getId();
        String loginJson = objectMapper.writeValueAsString(
                new LoginPayload("  " + user.getEmail().toUpperCase() + "  ", PASSWORD)
        );

        MvcResult result = mockMvc.perform(post("/api/v1/auth/login")
                        .session(csrf.session())
                        .header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(user.getId().toString()))
                .andExpect(jsonPath("$.email").value(user.getEmail()))
                .andReturn();

        MockHttpSession authenticatedSession =
                (MockHttpSession) result.getRequest().getSession(false);
        assertNotNull(authenticatedSession);
        assertNotEquals(oldSessionId, authenticatedSession.getId());

        mockMvc.perform(get("/api/v1/auth/me").session(authenticatedSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(user.getId().toString()))
                .andExpect(jsonPath("$.email").value(user.getEmail()));

        Object storedContext = authenticatedSession.getAttribute(
                HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY
        );
        assertNotNull(storedContext);
        Object principal = ((org.springframework.security.core.context.SecurityContext) storedContext)
                .getAuthentication()
                .getPrincipal();
        assertNull(((TeamOsPrincipal) principal).getPassword());
    }

    @Test
    void loginRejectsInvalidCredentialsWithoutRevealingAccountState() throws Exception {
        CsrfState csrf = getCsrfState();
        String loginJson = objectMapper.writeValueAsString(
                new LoginPayload(user.getEmail(), "incorrect-password")
        );

        mockMvc.perform(post("/api/v1/auth/login")
                        .session(csrf.session())
                        .header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Invalid email or password"));
    }

    @Test
    void loginRequiresCsrfToken() throws Exception {
        String loginJson = objectMapper.writeValueAsString(
                new LoginPayload(user.getEmail(), PASSWORD)
        );

        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson))
                .andExpect(status().isForbidden());
    }

    @Test
    void logoutInvalidatesAuthenticatedSession() throws Exception {
        CsrfState csrf = getCsrfState();
        String loginJson = objectMapper.writeValueAsString(
                new LoginPayload(user.getEmail(), PASSWORD)
        );
        MvcResult loginResult = mockMvc.perform(post("/api/v1/auth/login")
                        .session(csrf.session())
                        .header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson))
                .andExpect(status().isOk())
                .andReturn();

        HttpSession authenticatedSession = loginResult.getRequest().getSession(false);
        assertNotNull(authenticatedSession);
        mockMvc.perform(post("/api/v1/auth/logout")
                        .session((MockHttpSession) authenticatedSession)
                        .header(csrf.headerName(), csrf.token()))
                .andExpect(status().isNoContent());

        org.junit.jupiter.api.Assertions.assertThrows(
                IllegalStateException.class,
                () -> authenticatedSession.getAttribute("test")
        );
    }

    @Test
    void changePasswordStoresBcryptHashAndPreservesAuthenticatedSession() throws Exception {
        AuthenticatedState authenticated = authenticate();
        AuthenticatedState otherSession = authenticate();
        String sessionId = authenticated.session().getId();
        String newPassword = "a different secure password";

        mockMvc.perform(post("/api/v1/auth/change-password")
                        .session(authenticated.session())
                        .header(authenticated.headerName(), authenticated.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new ChangePasswordPayload(PASSWORD, newPassword)
                        )))
                .andExpect(status().isNoContent());

        assertEquals(sessionId, authenticated.session().getId());
        String storedHash = userRepository.findCredentialsById(user.getId())
                .orElseThrow()
                .getPasswordHash();
        assertNotEquals(newPassword, storedHash);
        assertTrue(passwordEncoder.matches(newPassword, storedHash));
        assertFalse(passwordEncoder.matches(PASSWORD, storedHash));

        TestTransaction.flagForCommit();
        TestTransaction.end();

        mockMvc.perform(get("/api/v1/auth/me").session(authenticated.session()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(user.getId().toString()));
        mockMvc.perform(get("/api/v1/auth/me").session(otherSession.session()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void corsAllowsTheCsrfHeaderReturnedByTheCsrfEndpoint() throws Exception {
        CsrfState csrf = getCsrfState();
        MvcResult result = mockMvc.perform(options("/api/v1/auth/change-password")
                        .header("Origin", "http://localhost:5173")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", csrf.headerName()))
                .andReturn();

        assertEquals(200, result.getResponse().getStatus());
        String allowedHeaders = result.getResponse().getHeader("Access-Control-Allow-Headers");
        assertNotNull(allowedHeaders);
        assertTrue(allowedHeaders.toLowerCase().contains(csrf.headerName().toLowerCase()));
    }

    @Test
    void changePasswordRejectsAnIncorrectCurrentPassword() throws Exception {
        AuthenticatedState authenticated = authenticate();

        mockMvc.perform(post("/api/v1/auth/change-password")
                        .session(authenticated.session())
                        .header(authenticated.headerName(), authenticated.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new ChangePasswordPayload("incorrect current password", "a secure new password")
                        )))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Current password is incorrect."));

        String storedHash = userRepository.findCredentialsById(user.getId()).orElseThrow().getPasswordHash();
        assertTrue(passwordEncoder.matches(PASSWORD, storedHash));
    }

    @Test
    void changePasswordRejectsAnInvalidNewPassword() throws Exception {
        AuthenticatedState authenticated = authenticate();

        mockMvc.perform(post("/api/v1/auth/change-password")
                        .session(authenticated.session())
                        .header(authenticated.headerName(), authenticated.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new ChangePasswordPayload(PASSWORD, "too-short")
                        )))
                .andExpect(status().isBadRequest());
    }

    @Test
    void changePasswordRejectsNewPasswordOverBcryptByteLimit() throws Exception {
        AuthenticatedState authenticated = authenticate();

        mockMvc.perform(post("/api/v1/auth/change-password")
                        .session(authenticated.session())
                        .header(authenticated.headerName(), authenticated.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new ChangePasswordPayload(PASSWORD, "\u00E9".repeat(37))
                        )))
                .andExpect(status().isBadRequest());
    }

    @Test
    void changePasswordRejectsTheCurrentPasswordAsTheNewPassword() throws Exception {
        AuthenticatedState authenticated = authenticate();

        mockMvc.perform(post("/api/v1/auth/change-password")
                        .session(authenticated.session())
                        .header(authenticated.headerName(), authenticated.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new ChangePasswordPayload(PASSWORD, PASSWORD)
                        )))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(
                        "Choose a new password that differs from your current password."
                ));
    }

    @Test
    void changePasswordRequiresAuthenticationAndCsrf() throws Exception {
        String body = objectMapper.writeValueAsString(
                new ChangePasswordPayload(PASSWORD, "a secure new password")
        );
        CsrfState anonymousCsrf = getCsrfState();
        mockMvc.perform(post("/api/v1/auth/change-password")
                        .session(anonymousCsrf.session())
                        .header(anonymousCsrf.headerName(), anonymousCsrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized());

        AuthenticatedState authenticated = authenticate();
        mockMvc.perform(post("/api/v1/auth/change-password")
                        .session(authenticated.session())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden());
    }

    @Test
    void repeatedIncorrectCurrentPasswordsAreRateLimited() throws Exception {
        AuthenticatedState authenticated = authenticate();
        String body = objectMapper.writeValueAsString(
                new ChangePasswordPayload("incorrect current password", "a secure new password")
        );
        for (int attempt = 0; attempt < 5; attempt++) {
            mockMvc.perform(post("/api/v1/auth/change-password")
                            .session(authenticated.session())
                            .header(authenticated.headerName(), authenticated.token())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isBadRequest());
        }
        mockMvc.perform(post("/api/v1/auth/change-password")
                        .session(authenticated.session())
                        .header(authenticated.headerName(), authenticated.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isTooManyRequests());
    }

    private AuthenticatedState authenticate() throws Exception {
        CsrfState csrf = getCsrfState();
        MvcResult login = mockMvc.perform(post("/api/v1/auth/login")
                        .session(csrf.session())
                        .header(csrf.headerName(), csrf.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginPayload(user.getEmail(), PASSWORD))))
                .andExpect(status().isOk())
                .andReturn();
        return new AuthenticatedState(
                (MockHttpSession) login.getRequest().getSession(false),
                csrf.headerName(),
                csrf.token()
        );
    }

    private CsrfState getCsrfState() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/auth/csrf"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andReturn();
        JsonNode response = objectMapper.readTree(result.getResponse().getContentAsString());
        MockHttpSession session = (MockHttpSession) result.getRequest().getSession(false);
        return new CsrfState(
                response.get("token").asText(),
                response.get("headerName").asText(),
                session
        );
    }

    private record LoginPayload(String email, String password) {
    }

    private record CsrfState(String token, String headerName, MockHttpSession session) {
    }

    private record AuthenticatedState(MockHttpSession session, String headerName, String token) {
    }

    private record ChangePasswordPayload(String currentPassword, String newPassword) {
    }
}
