package com.teamos.membership.service;

import com.teamos.common.exception.TenantResourceNotFoundException;
import com.teamos.security.CurrentUserProvider;
import com.teamos.user.entity.User;
import com.teamos.user.repository.UserRepository;
import com.teamos.user.util.EmailNormalizer;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

@Service
public class OrganizationInvitationAcceptanceService {

    private final InvitationAcceptanceWorkflow invitationAcceptanceWorkflow;
    private final CurrentUserProvider currentUserProvider;
    private final UserRepository userRepository;

    public OrganizationInvitationAcceptanceService(
            InvitationAcceptanceWorkflow invitationAcceptanceWorkflow,
            CurrentUserProvider currentUserProvider,
            UserRepository userRepository
    ) {
        this.invitationAcceptanceWorkflow = Objects.requireNonNull(
                invitationAcceptanceWorkflow,
                "Invitation acceptance workflow must not be null"
        );
        this.currentUserProvider = Objects.requireNonNull(
                currentUserProvider,
                "Current user provider must not be null"
        );
        this.userRepository = Objects.requireNonNull(userRepository, "User repository must not be null");
    }

    @Transactional
    public AcceptanceOutcome accept(String rawToken) {
        InvitationAcceptanceWorkflow.InvitationLocator locator =
                invitationAcceptanceWorkflow.locate(rawToken);
        InvitationAcceptanceWorkflow.InvitationResolution resolution =
                invitationAcceptanceWorkflow.lockAndValidate(locator);
        if (resolution instanceof InvitationAcceptanceWorkflow.ExpiredInvitation) {
            return AcceptanceOutcome.EXPIRED;
        }
        InvitationAcceptanceWorkflow.AvailableInvitation invitation =
                (InvitationAcceptanceWorkflow.AvailableInvitation) resolution;

        User user = userRepository.findById(currentUserProvider.getCurrentUserId())
                .orElseThrow(OrganizationInvitationAcceptanceService::unavailable);
        if (!EmailNormalizer.normalize(user.getEmail())
                .equals(invitation.invitation().getEmailNormalized())) {
            throw unavailable();
        }

        invitationAcceptanceWorkflow.createMemberAndAccept(invitation, user);
        return AcceptanceOutcome.ACCEPTED;
    }

    private static TenantResourceNotFoundException unavailable() {
        return new TenantResourceNotFoundException();
    }

    public enum AcceptanceOutcome {
        ACCEPTED,
        EXPIRED
    }
}
