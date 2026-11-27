package com.teamos.activity.controller;

import com.teamos.activity.entity.ActivityEvent;
import com.teamos.activity.entity.ActivityEventType;
import com.teamos.activity.entity.ActivityMetadata;
import com.teamos.activity.entity.ActivityResourceType;
import com.teamos.config.PostgreSqlTestContainerConfiguration;
import com.teamos.membership.entity.Membership;
import com.teamos.membership.entity.MembershipRole;
import com.teamos.membership.entity.MembershipStatus;
import com.teamos.organization.entity.Organization;
import com.teamos.organization.entity.OrganizationStatus;
import com.teamos.security.TeamOsPrincipal;
import com.teamos.user.entity.User;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@Import(PostgreSqlTestContainerConfiguration.class)
@Transactional
class ActivityControllerIntegrationTest {

    private final WebApplicationContext applicationContext;
    private final EntityManager entityManager;
    private MockMvc mockMvc;

    @Autowired
    ActivityControllerIntegrationTest(
            WebApplicationContext applicationContext,
            EntityManager entityManager
    ) {
        this.applicationContext = applicationContext;
        this.entityManager = entityManager;
    }

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(applicationContext)
                .apply(springSecurity())
                .build();
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @ParameterizedTest
    @EnumSource(MembershipRole.class)
    void everyActiveOrganizationRoleCanReadPaginatedActivity(MembershipRole role) throws Exception {
        TestData data = createTestData(role, MembershipStatus.ACTIVE, OrganizationStatus.ACTIVE, 23);
        MockHttpSession session = authenticatedSession(data.userId());
        String basePath = basePath(data.organizationId());

        String firstPage = mockMvc.perform(get(basePath).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(20))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(23))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.hasNext").value(true))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertFalse(firstPage.contains("password"));
        assertFalse(firstPage.contains("email"));

        mockMvc.perform(get(basePath).param("page", "1").param("size", "20").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(3))
                .andExpect(jsonPath("$.hasPrevious").value(true))
                .andExpect(jsonPath("$.hasNext").value(false));
    }

    @Test
    void organizationIdCannotBeUsedToReadAnotherTenantsActivity() throws Exception {
        TestData caller = createTestData(
                MembershipRole.OWNER,
                MembershipStatus.ACTIVE,
                OrganizationStatus.ACTIVE,
                0
        );
        TestData otherTenant = createTestData(
                MembershipRole.OWNER,
                MembershipStatus.ACTIVE,
                OrganizationStatus.ACTIVE,
                1
        );

        mockMvc.perform(get(basePath(otherTenant.organizationId()))
                        .session(authenticatedSession(caller.userId())))
                .andExpect(status().isForbidden());
    }

    @Test
    void responseIncludesOnlyAllowlistedMetadataAndPublicEventFields() throws Exception {
        TestData data = createTestData(
                MembershipRole.MEMBER,
                MembershipStatus.ACTIVE,
                OrganizationStatus.ACTIVE,
                1
        );

        String response = mockMvc.perform(get(basePath(data.organizationId()))
                        .session(authenticatedSession(data.userId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].metadata.changedFields[0]").value("name"))
                .andExpect(jsonPath("$.items[0].actorId").value(data.userId().toString()))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertFalse(response.contains("password"));
        assertFalse(response.contains("email"));
    }

    @Test
    void suspendedMembershipCannotReadActivity() throws Exception {
        TestData data = createTestData(
                MembershipRole.MEMBER,
                MembershipStatus.SUSPENDED,
                OrganizationStatus.ACTIVE,
                1
        );

        mockMvc.perform(get(basePath(data.organizationId()))
                        .session(authenticatedSession(data.userId())))
                .andExpect(status().isForbidden());
    }

    @ParameterizedTest
    @EnumSource(value = OrganizationStatus.class, names = {"SUSPENDED", "ARCHIVED"})
    void inactiveOrganizationCannotExposeActivity(OrganizationStatus status) throws Exception {
        TestData data = createTestData(
                MembershipRole.MEMBER,
                MembershipStatus.ACTIVE,
                status,
                1
        );

        mockMvc.perform(get(basePath(data.organizationId()))
                        .session(authenticatedSession(data.userId())))
                .andExpect(status().isForbidden());
    }

    @Test
    void invalidPaginationIsRejectedAndPageSizeIsBounded() throws Exception {
        TestData data = createTestData(
                MembershipRole.MEMBER,
                MembershipStatus.ACTIVE,
                OrganizationStatus.ACTIVE,
                0
        );
        MockHttpSession session = authenticatedSession(data.userId());
        String path = basePath(data.organizationId());

        mockMvc.perform(get(path).param("page", "-1").session(session))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(path).param("size", "0").session(session))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(path).param("size", "101").session(session))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(path).param("size", "not-a-number").session(session))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(path).param("size", "100").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.size").value(100));
    }

    @Test
    void activityApiRequiresAuthentication() throws Exception {
        mockMvc.perform(get(basePath(UUID.randomUUID())))
                .andExpect(status().isUnauthorized());
    }

    private TestData createTestData(
            MembershipRole role,
            MembershipStatus membershipStatus,
            OrganizationStatus organizationStatus,
            int activityCount
    ) {
        String suffix = UUID.randomUUID().toString();
        User user = createUser("activity-" + suffix + "@example.com");
        Organization organization = createOrganization("activity-" + suffix, organizationStatus);
        entityManager.persist(user);
        entityManager.persist(organization);
        entityManager.persist(createMembership(user, organization, role, membershipStatus));

        for (int index = 0; index < activityCount; index++) {
            ActivityEventType eventType = index == 0
                    ? ActivityEventType.PROJECT_UPDATED
                    : ActivityEventType.PROJECT_CREATED;
            ActivityMetadata metadata = index == 0
                    ? ActivityMetadata.changedFields(List.of("name"))
                    : null;
            entityManager.persist(ActivityEvent.create(
                    organization,
                    user,
                    eventType,
                    ActivityResourceType.PROJECT,
                    UUID.randomUUID(),
                    metadata
            ));
        }
        entityManager.flush();
        return new TestData(user.getId(), organization.getId());
    }

    private User createUser(String email) {
        User user = BeanUtils.instantiateClass(User.class);
        ReflectionTestUtils.setField(user, "email", email);
        ReflectionTestUtils.setField(user, "passwordHash", "test-password-hash");
        return user;
    }

    private Organization createOrganization(String slug, OrganizationStatus status) {
        Organization organization = Organization.createActive("Activity Test Organization", slug);
        ReflectionTestUtils.setField(organization, "status", status);
        return organization;
    }

    private Membership createMembership(
            User user,
            Organization organization,
            MembershipRole role,
            MembershipStatus status
    ) {
        Membership membership = BeanUtils.instantiateClass(Membership.class);
        ReflectionTestUtils.setField(membership, "user", user);
        ReflectionTestUtils.setField(membership, "organization", organization);
        ReflectionTestUtils.setField(membership, "role", role);
        ReflectionTestUtils.setField(membership, "status", status);
        return membership;
    }

    private MockHttpSession authenticatedSession(UUID userId) {
        TeamOsPrincipal principal = new TeamOsPrincipal(userId, "session-user@example.com", null);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                principal,
                null,
                principal.getAuthorities()
        ));
        MockHttpSession session = new MockHttpSession();
        session.setAttribute(
                HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                context
        );
        return session;
    }

    private static String basePath(UUID organizationId) {
        return "/api/v1/organizations/" + organizationId + "/activities";
    }

    private record TestData(UUID userId, UUID organizationId) {
    }
}
