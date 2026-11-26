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
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@Import(PostgreSqlTestContainerConfiguration.class)
@Transactional
class AuthControllerSecurityTest {

    private static final String PASSWORD = "correct horse battery staple";

    private final WebApplicationContext applicationContext;
    private final EntityManager entityManager;
    private final PasswordEncoder passwordEncoder;
    private final ObjectMapper objectMapper;

    private MockMvc mockMvc;
    private User user;

    @Autowired
    AuthControllerSecurityTest(
            WebApplicationContext applicationContext,
            EntityManager entityManager,
            PasswordEncoder passwordEncoder,
            ObjectMapper objectMapper
    ) {
        this.applicationContext = applicationContext;
        this.entityManager = entityManager;
        this.passwordEncoder = passwordEncoder;
        this.objectMapper = objectMapper;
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
}
