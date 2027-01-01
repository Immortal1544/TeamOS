package com.teamos.auth.service;

import com.teamos.auth.dto.RegistrationRequest;
import com.teamos.auth.dto.RegistrationResponse;
import com.teamos.auth.entity.EmailVerificationIssueReason;
import com.teamos.auth.exception.InvalidRegistrationException;
import com.teamos.auth.exception.RegistrationConflictException;
import com.teamos.membership.entity.Membership;
import com.teamos.membership.service.MembershipService;
import com.teamos.organization.entity.Organization;
import com.teamos.organization.service.OrganizationService;
import com.teamos.organization.util.OrganizationSlugNormalizer;
import com.teamos.user.entity.User;
import com.teamos.user.service.UserService;
import com.teamos.user.util.EmailNormalizer;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.Set;

@Service
public class AccountRegistrationService {

    private static final int MIN_PASSWORD_LENGTH = 12;
    private static final int MAX_BCRYPT_PASSWORD_BYTES = 72;
    private static final Set<String> REGISTRATION_UNIQUE_CONSTRAINTS = Set.of(
            "ux_users_email_lower",
            "ux_organizations_slug_lower",
            "uq_memberships_user_organization"
    );

    private final UserService userService;
    private final OrganizationService organizationService;
    private final MembershipService membershipService;
    private final PasswordEncoder passwordEncoder;
    private final EmailVerificationIssuanceService emailVerificationIssuanceService;

    public AccountRegistrationService(
            UserService userService,
            OrganizationService organizationService,
            MembershipService membershipService,
            PasswordEncoder passwordEncoder,
            EmailVerificationIssuanceService emailVerificationIssuanceService
    ) {
        this.userService = userService;
        this.organizationService = organizationService;
        this.membershipService = membershipService;
        this.passwordEncoder = passwordEncoder;
        this.emailVerificationIssuanceService = emailVerificationIssuanceService;
    }

    @Transactional
    public RegistrationResponse register(RegistrationRequest request) {
        if (request == null) {
            throw new InvalidRegistrationException("Registration request is required");
        }

        String email = normalizeEmail(request.email());
        String slug = normalizeSlug(request.organizationSlug());
        String organizationName = normalizeOrganizationName(request.organizationName());
        String password = validatePassword(request.password());

        boolean emailExists = userService.existsByEmail(email);
        boolean slugExists = organizationService.existsBySlug(slug);
        if (emailExists || slugExists) {
            throw new RegistrationConflictException();
        }

        String passwordHash = passwordEncoder.encode(password);
        try {
            User user = userService.createForRegistration(email, passwordHash);
            Organization organization = organizationService.createActive(
                    organizationName,
                    slug
            );
            Membership membership = membershipService.createOwner(user, organization);
            emailVerificationIssuanceService.issue(user, EmailVerificationIssueReason.REGISTRATION);

            return new RegistrationResponse(
                    new RegistrationResponse.UserSummary(user.getId(), user.getEmail()),
                    new RegistrationResponse.OrganizationSummary(
                            organization.getId(),
                            organization.getName(),
                            organization.getSlug()
                    ),
                    new RegistrationResponse.MembershipSummary(
                            membership.getRole(),
                            membership.getStatus()
                    )
            );
        } catch (DataIntegrityViolationException exception) {
            if (isRegistrationUniqueConstraintViolation(exception)) {
                throw new RegistrationConflictException();
            }
            throw exception;
        }
    }

    private static String normalizeEmail(String email) {
        try {
            return EmailNormalizer.normalize(email);
        } catch (IllegalArgumentException exception) {
            throw new InvalidRegistrationException("Email address is invalid");
        }
    }

    private static String normalizeSlug(String slug) {
        try {
            return OrganizationSlugNormalizer.normalize(slug);
        } catch (IllegalArgumentException exception) {
            throw new InvalidRegistrationException("Organization slug is invalid");
        }
    }

    private static String normalizeOrganizationName(String name) {
        if (name == null) {
            throw new InvalidRegistrationException("Organization name is required");
        }

        String normalizedName = name.strip();
        if (normalizedName.isEmpty() || normalizedName.length() > 150) {
            throw new InvalidRegistrationException(
                    "Organization name must contain between 1 and 150 characters"
            );
        }
        return normalizedName;
    }

    private static String validatePassword(String password) {
        if (password == null
                || password.codePointCount(0, password.length()) < MIN_PASSWORD_LENGTH) {
            throw new InvalidRegistrationException(
                    "Password must contain at least 12 characters"
            );
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > MAX_BCRYPT_PASSWORD_BYTES) {
            throw new InvalidRegistrationException(
                    "Password must not exceed 72 UTF-8 bytes"
            );
        }
        return password;
    }

    private static boolean isRegistrationUniqueConstraintViolation(Throwable exception) {
        Throwable cause = exception;
        while (cause != null) {
            if (cause instanceof ConstraintViolationException violation
                    && REGISTRATION_UNIQUE_CONSTRAINTS.contains(violation.getConstraintName())) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }
}
