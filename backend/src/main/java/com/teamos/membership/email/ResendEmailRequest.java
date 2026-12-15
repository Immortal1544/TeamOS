package com.teamos.membership.email;

import java.util.List;
import java.util.Objects;

public record ResendEmailRequest(
        String from,
        List<String> to,
        String subject,
        String html,
        String text
) {

    public ResendEmailRequest {
        Objects.requireNonNull(from, "Sender must not be null");
        to = List.copyOf(Objects.requireNonNull(to, "Recipients must not be null"));
        Objects.requireNonNull(subject, "Subject must not be null");
        Objects.requireNonNull(html, "HTML body must not be null");
        Objects.requireNonNull(text, "Text body must not be null");
    }

    @Override
    public String toString() {
        return "ResendEmailRequest[from=<redacted>, to=<redacted>, content=<redacted>]";
    }
}
