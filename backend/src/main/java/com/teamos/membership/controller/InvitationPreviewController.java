package com.teamos.membership.controller;

import com.teamos.membership.dto.InvitationPreviewRequest;
import com.teamos.membership.dto.InvitationPreviewResponse;
import com.teamos.membership.service.InvitationPreviewService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/invitations")
public class InvitationPreviewController {

    private final InvitationPreviewService invitationPreviewService;

    public InvitationPreviewController(InvitationPreviewService invitationPreviewService) {
        this.invitationPreviewService = invitationPreviewService;
    }

    @PostMapping("/preview")
    public InvitationPreviewResponse preview(
            @RequestBody(required = false) InvitationPreviewRequest request
    ) {
        return invitationPreviewService.preview(request == null ? null : request.token());
    }
}
