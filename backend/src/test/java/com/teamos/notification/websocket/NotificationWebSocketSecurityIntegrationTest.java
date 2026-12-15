package com.teamos.notification.websocket;

import com.teamos.config.PostgreSqlTestContainerConfiguration;
import com.teamos.membership.entity.Membership;
import com.teamos.membership.entity.MembershipStatus;
import com.teamos.organization.entity.Organization;
import com.teamos.organization.entity.OrganizationStatus;
import com.teamos.security.TeamOsPrincipal;
import com.teamos.user.entity.User;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

@SpringBootTest
@Import(PostgreSqlTestContainerConfiguration.class)
@Transactional
class NotificationWebSocketSecurityIntegrationTest {

    private final MessageChannel clientInboundChannel;
    private final EntityManager entityManager;
    private final CsrfTokenRepository csrfTokenRepository;
    private final NotificationMembershipOutboundAuthorizationInterceptor outboundAuthorization;

    @Autowired
    NotificationWebSocketSecurityIntegrationTest(
            @Qualifier("clientInboundChannel") MessageChannel clientInboundChannel,
            EntityManager entityManager,
            CsrfTokenRepository csrfTokenRepository,
            NotificationMembershipOutboundAuthorizationInterceptor outboundAuthorization
    ) {
        this.clientInboundChannel = clientInboundChannel;
        this.entityManager = entityManager;
        this.csrfTokenRepository = csrfTokenRepository;
        this.outboundAuthorization = outboundAuthorization;
    }

    @BeforeEach
    void databaseIsReady() {
        // Force schema/database access before each channel-security assertion.
        entityManager.createNativeQuery("select 1").getSingleResult();
    }

    @Test
    void rejectsConnectWithoutCsrfToken() {
        assertThrows(MessagingException.class, () -> clientInboundChannel.send(
                stompMessage(StompCommand.CONNECT, authenticated(UUID.randomUUID()), null, null)
        ));
    }

    @Test
    void rejectsConnectWithInvalidCsrfToken() {
        CsrfState validToken = newCsrfToken();
        CsrfState invalidToken = new CsrfState(
                validToken.sessionToken(),
                validToken.requestToken() + "invalid"
        );

        assertThrows(MessagingException.class, () -> clientInboundChannel.send(
                stompMessage(
                        StompCommand.CONNECT,
                        authenticated(UUID.randomUUID()),
                        null,
                        invalidToken
                )
        ));
    }

    @Test
    void acceptsAuthenticatedConnectWithSessionCsrfToken() {
        CsrfState csrfToken = newCsrfToken();
        Message<?> connect = stompMessage(
                StompCommand.CONNECT,
                authenticated(UUID.randomUUID()),
                null,
                csrfToken
        );

        assertDoesNotThrow(() -> clientInboundChannel.send(connect));
    }

    @Test
    void rejectsUnauthenticatedConnectEvenWithCsrfToken() {
        CsrfState csrfToken = newCsrfToken();
        assertThrows(MessagingException.class, () -> clientInboundChannel.send(
                stompMessage(StompCommand.CONNECT, null, null, csrfToken)
        ));
    }

    @Test
    void allowsOnlySelfSubscriptionWithActiveMembershipAndActiveOrganization() {
        TestOrganization organization = createOrganization(MembershipStatus.ACTIVE, true);
        assertDoesNotThrow(() -> clientInboundChannel.send(stompMessage(
                StompCommand.SUBSCRIBE,
                authenticated(organization.userId()),
                destination(organization.organizationId(), organization.userId()),
                null
        )));
    }

    @Test
    void rejectsOtherUsersOrganizationsWithoutMembershipAndSuspendedMembership() {
        TestOrganization active = createOrganization(MembershipStatus.ACTIVE, true);
        assertThrows(MessagingException.class, () -> clientInboundChannel.send(stompMessage(
                StompCommand.SUBSCRIBE,
                authenticated(active.userId()),
                destination(active.organizationId(), UUID.randomUUID()),
                null
        )));

        TestOrganization outsider = createOrganization(MembershipStatus.ACTIVE, false);
        assertThrows(MessagingException.class, () -> clientInboundChannel.send(stompMessage(
                StompCommand.SUBSCRIBE,
                authenticated(outsider.userId()),
                destination(outsider.organizationId(), outsider.userId()),
                null
        )));

        TestOrganization suspended = createOrganization(MembershipStatus.SUSPENDED, true);
        assertThrows(MessagingException.class, () -> clientInboundChannel.send(stompMessage(
                StompCommand.SUBSCRIBE,
                authenticated(suspended.userId()),
                destination(suspended.organizationId(), suspended.userId()),
                null
        )));
    }

    @Test
    void rejectsSubscriptionsAndOutboundNotificationsForInactiveOrganizations() {
        for (OrganizationStatus status : new OrganizationStatus[]{
                OrganizationStatus.SUSPENDED,
                OrganizationStatus.ARCHIVED
        }) {
            TestOrganization organization = createOrganization(
                    MembershipStatus.ACTIVE,
                    true,
                    status
            );
            String destination = destination(organization.organizationId(), organization.userId());

            assertThrows(MessagingException.class, () -> clientInboundChannel.send(stompMessage(
                    StompCommand.SUBSCRIBE,
                    authenticated(organization.userId()),
                    destination,
                    null
            )));
            assertNull(outboundAuthorization.preSend(
                    notificationMessage(destination),
                    mock(MessageChannel.class)
            ));
        }
    }

    @Test
    void rejectsClientSendAndUnsupportedOrMalformedDestinations() {
        TestOrganization organization = createOrganization(MembershipStatus.ACTIVE, true);
        Authentication authentication = authenticated(organization.userId());
        String validDestination = destination(
                organization.organizationId(),
                organization.userId()
        );

        assertThrows(MessagingException.class, () -> clientInboundChannel.send(stompMessage(
                StompCommand.SEND,
                authentication,
                validDestination,
                null
        )));
        assertThrows(MessagingException.class, () -> clientInboundChannel.send(stompMessage(
                StompCommand.SUBSCRIBE,
                authentication,
                "/topic/other/" + organization.userId(),
                null
        )));
        assertThrows(MessagingException.class, () -> clientInboundChannel.send(stompMessage(
                StompCommand.SUBSCRIBE,
                authentication,
                validDestination + "/extra",
                null
        )));
        assertThrows(MessagingException.class, () -> clientInboundChannel.send(stompMessage(
                StompCommand.ACK,
                authentication,
                null,
                null
        )));
    }

    @Test
    void outboundNotificationsStopAfterTheRecipientLosesOrganizationMembership() {
        TestOrganization organization = createOrganization(MembershipStatus.ACTIVE, true);
        Message<?> notification = notificationMessage(
                destination(organization.organizationId(), organization.userId())
        );

        assertNotNull(outboundAuthorization.preSend(notification, mock(MessageChannel.class)));
        entityManager.createQuery("delete from Membership membership "
                        + "where membership.user.id = :userId "
                        + "and membership.organization.id = :organizationId")
                .setParameter("userId", organization.userId())
                .setParameter("organizationId", organization.organizationId())
                .executeUpdate();
        entityManager.flush();

        assertNull(outboundAuthorization.preSend(notification, mock(MessageChannel.class)));
    }

    private CsrfState newCsrfToken() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpServletResponse response = new MockHttpServletResponse();
        CsrfToken token = csrfTokenRepository.generateToken(request);
        csrfTokenRepository.saveToken(token, request, response);
        XorCsrfTokenRequestAttributeHandler requestHandler =
                new XorCsrfTokenRequestAttributeHandler();
        requestHandler.handle(request, response, () -> token);
        CsrfToken exposedToken = (CsrfToken) request.getAttribute(token.getParameterName());
        return new CsrfState(token, exposedToken.getToken());
    }

    private Message<?> stompMessage(
            StompCommand command,
            Authentication authentication,
            String destination,
            CsrfState csrfToken
    ) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
        accessor.setSessionId("security-test-session");
        if (command == StompCommand.SUBSCRIBE) {
            accessor.setSubscriptionId(UUID.randomUUID().toString());
        }
        accessor.setUser(authentication);
        if (destination != null) {
            accessor.setDestination(destination);
        }
        if (csrfToken != null) {
            accessor.setNativeHeader(
                    csrfToken.sessionToken().getHeaderName(),
                    csrfToken.requestToken()
            );
            accessor.setSessionAttributes(Map.of(
                    CsrfToken.class.getName(),
                    csrfToken.sessionToken()
            ));
        }
        accessor.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private static Message<?> notificationMessage(String destination) {
        var headers = org.springframework.messaging.simp.SimpMessageHeaderAccessor.create(
                SimpMessageType.MESSAGE
        );
        headers.setDestination(destination);
        headers.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], headers.getMessageHeaders());
    }

    private TestOrganization createOrganization(
            MembershipStatus membershipStatus,
            boolean addMembership
    ) {
        return createOrganization(membershipStatus, addMembership, OrganizationStatus.ACTIVE);
    }

    private TestOrganization createOrganization(
            MembershipStatus membershipStatus,
            boolean addMembership,
            OrganizationStatus organizationStatus
    ) {
        String suffix = UUID.randomUUID().toString();
        User user = BeanUtils.instantiateClass(User.class);
        ReflectionTestUtils.setField(user, "email", "ws-" + suffix + "@example.com");
        ReflectionTestUtils.setField(user, "passwordHash", "test-password-hash");
        Organization organization = Organization.createActive(
                "WebSocket test " + suffix,
                "websocket-test-" + suffix
        );
        ReflectionTestUtils.setField(organization, "status", organizationStatus);
        entityManager.persist(user);
        entityManager.persist(organization);
        if (addMembership) {
            Membership membership = Membership.createOwner(user, organization);
            ReflectionTestUtils.setField(membership, "status", membershipStatus);
            entityManager.persist(membership);
        }
        entityManager.flush();
        return new TestOrganization(user.getId(), organization.getId());
    }

    private static Authentication authenticated(UUID userId) {
        TeamOsPrincipal principal = new TeamOsPrincipal(userId, "ws-user@example.com", null);
        return UsernamePasswordAuthenticationToken.authenticated(
                principal,
                null,
                principal.getAuthorities()
        );
    }

    private static String destination(UUID organizationId, UUID userId) {
        return "/topic/organizations/" + organizationId
                + "/users/" + userId + "/notifications";
    }

    private record TestOrganization(UUID userId, UUID organizationId) {
    }

    private record CsrfState(CsrfToken sessionToken, String requestToken) {
    }
}
