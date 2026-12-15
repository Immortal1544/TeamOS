package com.teamos.membership.email;

import com.teamos.membership.config.InvitationEmailProperties;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Objects;

@Component
public class InvitationEmailBuilder {

    private final InvitationEmailProperties properties;

    public InvitationEmailBuilder(InvitationEmailProperties properties) {
        this.properties = Objects.requireNonNull(properties, "Email properties must not be null");
    }

    public ResendEmailRequest build(
            InvitationEmailDeliveryData deliveryData,
            String rawToken,
            String recipient
    ) {
        Objects.requireNonNull(deliveryData, "Delivery data must not be null");                         
        Objects.requireNonNull(rawToken, "Invitation token must not be null");
        Objects.requireNonNull(recipient, "Recipient must not be null");

        URI acceptanceUri = properties.getApplicationBaseUrl()
                .resolve(properties.getAcceptancePath().substring(1));
        String acceptanceUrl = UriComponentsBuilder.fromUri(acceptanceUri)
        .fragment("token=" + rawToken)
        .build()
        .toUriString();
        String expiry = DateTimeFormatter.ISO_INSTANT.format(deliveryData.expiresAt());
        String sender = properties.getSenderName() + " <" + properties.getSenderEmail() + ">";
        String subject = "You are invited to join a TeamOS organization";
        String text = "You have been invited to join a TeamOS organization as a MEMBER.\n"
                + "Accept the invitation before " + expiry + ":\n" + acceptanceUrl;
        String html = "<p>You have been invited to join a TeamOS organization as a "
                + "<strong>MEMBER</strong>.</p><p>This invitation expires at "
                + escapeHtml(expiry) + ".</p><p><a href=\"" + escapeHtml(acceptanceUrl)
                + "\">Accept the invitation</a></p>";
        return new ResendEmailRequest(sender, List.of(recipient), subject, html, text);
    }

    private static String escapeHtml(String value) {
        return value.replace("&", "&amp;")
                .replace("\"", "&quot;")
                .replace("<", "&lt;")
                .replace(">", "&gt;");
    }
}
