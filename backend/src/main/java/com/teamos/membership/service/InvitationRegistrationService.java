package com.teamos.membership.service;

import com.teamos.common.exception.TenantResourceNotFoundException;
import com.teamos.membership.dto.InvitationRegistrationRequest;
import com.teamos.membership.exception.InvalidInvitationRegistrationException;
import com.teamos.membership.exception.MembershipConflictException;
import com.teamos.organization.entity.Organization;
import com.teamos.user.entity.User;
import com.teamos.user.service.UserService;
import com.teamos.user.util.EmailNormalizer;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.Objects;

@Service
public class InvitationRegistrationService {

    private static final int MIN_PASSWORD_LENGTH = 12;
    private static final int MAX_BCRYPT_PASSWORD_BYTES = 72;
    private static final String UNIQUE_USER_EMAIL_CONSTRAINT = "ux_users_email_lower";
    private static final String EMAIL_CONFLICT_DETAIL =
            "Registration conflicts with an existing account or organization identifier";

    private final InvitationAcceptanceWorkflow invitationAcceptanceWorkflow;
    private final UserService userService;
    private final PasswordEncoder passwordEncoder;

    public InvitationRegistrationService(
            InvitationAcceptanceWorkflow invitationAcceptanceWorkflow,
            UserService userService,
            PasswordEncoder passwordEncoder
    ) {
        this.invitationAcceptanceWorkflow = Objects.requireNonNull(
                invitationAcceptanceWorkflow,
                "Invitation acceptance workflow must not be null"
        );
        this.userService = Objects.requireNonNull(userService, "User service must not be null");
        this.passwordEncoder = Objects.requireNonNull(
                passwordEncoder,
                "Password encoder must not be null"
        );
    }

    @Transactional
    public RegistrationOutcome register(InvitationRegistrationRequest request) {
        if (request == null) {
            throw new InvalidInvitationRegistrationException();
        }

        String email = normalizeEmail(request.email());
        String password = validatePassword(request.password());
        InvitationAcceptanceWorkflow.InvitationLocator locator =
                invitationAcceptanceWorkflow.locate(request.token());
        if (!email.equals(locator.emailNormalized())) {
            throw unavailable();
        }

        String passwordHash = passwordEncoder.encode(password);
        InvitationAcceptanceWorkflow.InvitationResolution resolution =
                invitationAcceptanceWorkflow.lockAndValidate(locator);
        if (resolution instanceof InvitationAcceptanceWorkflow.ExpiredInvitation) {
            return RegistrationOutcome.EXPIRED;
        }
        InvitationAcceptanceWorkflow.AvailableInvitation invitation =
                (InvitationAcceptanceWorkflow.AvailableInvitation) resolution;
        if (!email.equals(invitation.invitation().getEmailNormalized())) {
            throw unavailable();
        }

        if (userService.existsByEmail(email)) {
            throw emailConflict();
        }

        User user;
        try {
            user = userService.createForRegistration(email, passwordHash);
        } catch (DataIntegrityViolationException exception) {
            if (isDuplicateEmail(exception)) {
                throw emailConflict();
            }
            throw exception;
        }

        invitationAcceptanceWorkflow.createMemberAndAccept(invitation, user);
        return RegistrationOutcome.CREATED;
    }

    private static String normalizeEmail(String email) {
        try {
            return EmailNormalizer.normalize(email);
        } catch (IllegalArgumentException exception) {
            throw new InvalidInvitationRegistrationException();
        }
    }

    private static String validatePassword(String password) {
        if (password == null
                || password.codePointCount(0, password.length()) < MIN_PASSWORD_LENGTH
                || password.isBlank()
                || password.getBytes(StandardCharsets.UTF_8).length > MAX_BCRYPT_PASSWORD_BYTES) {
            throw new InvalidInvitationRegistrationException();
        }
        return password;
    }

    private static boolean isDuplicateEmail(Throwable exception) {
        Throwable cause = exception;
        while (cause != null) {
            if (cause instanceof ConstraintViolationException violation
                    && UNIQUE_USER_EMAIL_CONSTRAINT.equals(violation.getConstraintName())) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }

    private static MembershipConflictException emailConflict() {
        return new MembershipConflictException(EMAIL_CONFLICT_DETAIL);
    }

    private static TenantResourceNotFoundException unavailable() {
        return new TenantResourceNotFoundException();
    }

    public enum RegistrationOutcome {
        CREATED,
        EXPIRED
    }
}
