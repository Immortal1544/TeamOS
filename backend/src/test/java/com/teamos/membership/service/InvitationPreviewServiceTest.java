package com.teamos.membership.service;

import com.teamos.common.exception.TenantResourceNotFoundException;
import com.teamos.membership.dto.InvitationPreviewData;
import com.teamos.membership.dto.InvitationPreviewResponse;
import com.teamos.membership.entity.MembershipRole;
import com.teamos.membership.entity.OrganizationInvitationStatus;
import com.teamos.membership.repository.OrganizationInvitationRepository;
import com.teamos.organization.entity.OrganizationStatus;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class InvitationPreviewServiceTest {

    @Test
    void hashesWellFormedTokenAndReturnsMinimalPreview() {
        OrganizationInvitationRepository repository = mock(OrganizationInvitationRepository.class);
        OrganizationInvitationTokenService tokenService =
                new OrganizationInvitationTokenService();
        InvitationPreviewService service = new InvitationPreviewService(repository, tokenService);
        OrganizationInvitationTokenService.GeneratedToken generatedToken = tokenService.generate();
        Instant expiresAt = Instant.parse("2026-12-16T12:00:00Z");
        InvitationPreviewData previewData = new InvitationPreviewData(
                "TeamOS workspace",
                expiresAt
        );
        InvitationPreviewResponse expected = new InvitationPreviewResponse(
                "TeamOS workspace",
                MembershipRole.MEMBER,
                expiresAt
        );
        when(repository.findValidPreviewByTokenHash(
                eq(generatedToken.tokenHash()),
                eq(OrganizationInvitationStatus.PENDING),
                any(Instant.class),
                eq(OrganizationStatus.ACTIVE)
        )).thenReturn(Optional.of(previewData));

        assertEquals(expected, service.preview(generatedToken.rawToken()));

        verify(repository).findValidPreviewByTokenHash(
                eq(generatedToken.tokenHash()),
                eq(OrganizationInvitationStatus.PENDING),
                any(Instant.class),
                eq(OrganizationStatus.ACTIVE)
        );
    }

    @Test
    void incorrectLengthIsRejectedBeforeHashingOrLookup() {
        assertRejectedBeforeProcessing("not-a-token");
    }

    @Test
    void invalidAlphabetIsRejectedBeforeHashingOrLookup() {
        assertRejectedBeforeProcessing("A".repeat(42) + "+");
    }

    @Test
    void nonCanonicalFinalBase64CharacterIsRejectedBeforeHashingOrLookup() {
        assertRejectedBeforeProcessing("A".repeat(42) + "B");
    }

    private static void assertRejectedBeforeProcessing(String rawToken) {
        OrganizationInvitationRepository repository = mock(OrganizationInvitationRepository.class);
        OrganizationInvitationTokenService tokenService =
                mock(OrganizationInvitationTokenService.class);
        InvitationPreviewService service = new InvitationPreviewService(repository, tokenService);
        when(tokenService.isValidFormat(rawToken)).thenReturn(false);

        TenantResourceNotFoundException exception = assertThrows(
                TenantResourceNotFoundException.class,
                () -> service.preview(rawToken)
        );

        assertEquals("Resource not found", exception.getMessage());
        verify(tokenService).isValidFormat(rawToken);
        verify(tokenService, org.mockito.Mockito.never()).hash(rawToken);
        verifyNoInteractions(repository);
    }

    @Test
    void nullTokenHasSameGenericUnavailableErrorWithoutHashLookup() {
        OrganizationInvitationRepository repository = mock(OrganizationInvitationRepository.class);
        OrganizationInvitationTokenService tokenService =
                mock(OrganizationInvitationTokenService.class);
        InvitationPreviewService service = new InvitationPreviewService(repository, tokenService);
        when(tokenService.isValidFormat(null)).thenReturn(false);

        TenantResourceNotFoundException exception = assertThrows(
                TenantResourceNotFoundException.class,
                () -> service.preview(null)
        );

        assertEquals("Resource not found", exception.getMessage());
        verify(tokenService).isValidFormat(null);
        verify(tokenService, org.mockito.Mockito.never()).hash(org.mockito.ArgumentMatchers.anyString());
        verifyNoInteractions(repository);
    }

    @Test
    void unknownWellFormedTokenHasSameGenericUnavailableError() {
        OrganizationInvitationRepository repository = mock(OrganizationInvitationRepository.class);
        OrganizationInvitationTokenService tokenService =
                mock(OrganizationInvitationTokenService.class);
        InvitationPreviewService service = new InvitationPreviewService(repository, tokenService);
        String rawToken = "c".repeat(43);
        when(tokenService.isValidFormat(rawToken)).thenReturn(true);
        when(tokenService.hash(rawToken)).thenReturn("d".repeat(64));
        when(repository.findValidPreviewByTokenHash(
                eq("d".repeat(64)),
                eq(OrganizationInvitationStatus.PENDING),
                any(Instant.class),
                eq(OrganizationStatus.ACTIVE)
        )).thenReturn(Optional.empty());

        TenantResourceNotFoundException exception = assertThrows(
                TenantResourceNotFoundException.class,
                () -> service.preview(rawToken)
        );

        assertEquals("Resource not found", exception.getMessage());
        org.junit.jupiter.api.Assertions.assertFalse(exception.getMessage().contains(rawToken));
        org.junit.jupiter.api.Assertions.assertFalse(exception.getMessage().contains("d".repeat(64)));
    }
}
