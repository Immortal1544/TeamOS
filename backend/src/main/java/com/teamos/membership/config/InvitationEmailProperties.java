package com.teamos.membership.config;

import com.teamos.membership.email.InvitationEmailDeliveryMode;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.net.URI;
import java.util.regex.Pattern;

@Validated
@ConfigurationProperties(prefix = "teamos.invitations.email")
public class InvitationEmailProperties {

    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
    private static final String RESEND_TEST_RECIPIENT = "delivered@resend.dev";

    @NotNull
    private InvitationEmailDeliveryMode mode = InvitationEmailDeliveryMode.DISABLED;
    private String resendApiKey;
    private String senderEmail;
    private String senderName;
    private URI applicationBaseUrl = URI.create("http://localhost:5173");
    private String approvedTestRecipient = RESEND_TEST_RECIPIENT;
    private String acceptancePath = "/invitations/accept";
    private boolean liveDeliveryOptIn;
    private boolean acceptanceFlowEnabled;
    private boolean workerEnabled;

    @Min(1)
    @Max(30)
    private int connectionTimeoutSeconds = 3;

    @Min(2)
    @Max(300)
    private int requestTimeoutSeconds = 10;

    @Min(1_000)
    @Max(3_600_000)
    private int workerIntervalMillis = 30_000;

    @Min(1)
    @Max(100)
    private int batchSize = 5;

    @Min(10)
    @Max(1_800)
    private int leaseDurationSeconds = 120;

    @Min(1)
    @Max(20)
    private int maximumAttempts = 8;

    @Min(1)
    @Max(3_600)
    private int initialRetryBackoffSeconds = 30;

    @Min(1)
    @Max(21_600)
    private int maximumRetryBackoffSeconds = 900;

    public InvitationEmailDeliveryMode getMode() {
        return mode;
    }

    public void setMode(InvitationEmailDeliveryMode mode) {
        this.mode = mode;
    }

    public String getResendApiKey() {
        return resendApiKey;
    }

    public void setResendApiKey(String resendApiKey) {
        this.resendApiKey = resendApiKey;
    }

    public String getSenderEmail() {
        return senderEmail;
    }

    public void setSenderEmail(String senderEmail) {
        this.senderEmail = senderEmail;
    }

    public String getSenderName() {
        return senderName;
    }

    public void setSenderName(String senderName) {
        this.senderName = senderName;
    }

    public URI getApplicationBaseUrl() {
        return applicationBaseUrl;
    }

    public void setApplicationBaseUrl(URI applicationBaseUrl) {
        this.applicationBaseUrl = applicationBaseUrl;
    }

    public String getApprovedTestRecipient() {
        return approvedTestRecipient;
    }

    public void setApprovedTestRecipient(String approvedTestRecipient) {
        this.approvedTestRecipient = approvedTestRecipient;
    }

    public String getAcceptancePath() {
        return acceptancePath;
    }

    public void setAcceptancePath(String acceptancePath) {
        this.acceptancePath = acceptancePath;
    }

    public boolean isLiveDeliveryOptIn() {
        return liveDeliveryOptIn;
    }

    public void setLiveDeliveryOptIn(boolean liveDeliveryOptIn) {
        this.liveDeliveryOptIn = liveDeliveryOptIn;
    }

    public boolean isAcceptanceFlowEnabled() {
        return acceptanceFlowEnabled;
    }

    public void setAcceptanceFlowEnabled(boolean acceptanceFlowEnabled) {
        this.acceptanceFlowEnabled = acceptanceFlowEnabled;
    }

    public boolean isWorkerEnabled() {
        return workerEnabled;
    }

    public void setWorkerEnabled(boolean workerEnabled) {
        this.workerEnabled = workerEnabled;
    }

    public int getConnectionTimeoutSeconds() {
        return connectionTimeoutSeconds;
    }

    public void setConnectionTimeoutSeconds(int connectionTimeoutSeconds) {
        this.connectionTimeoutSeconds = connectionTimeoutSeconds;
    }

    public int getRequestTimeoutSeconds() {
        return requestTimeoutSeconds;
    }

    public void setRequestTimeoutSeconds(int requestTimeoutSeconds) {
        this.requestTimeoutSeconds = requestTimeoutSeconds;
    }

    public int getWorkerIntervalMillis() {
        return workerIntervalMillis;
    }

    public void setWorkerIntervalMillis(int workerIntervalMillis) {
        this.workerIntervalMillis = workerIntervalMillis;
    }

    public int getBatchSize() {
        return batchSize;
    }

    public void setBatchSize(int batchSize) {
        this.batchSize = batchSize;
    }

    public int getLeaseDurationSeconds() {
        return leaseDurationSeconds;
    }

    public void setLeaseDurationSeconds(int leaseDurationSeconds) {
        this.leaseDurationSeconds = leaseDurationSeconds;
    }

    public int getMaximumAttempts() {
        return maximumAttempts;
    }

    public void setMaximumAttempts(int maximumAttempts) {
        this.maximumAttempts = maximumAttempts;
    }

    public int getInitialRetryBackoffSeconds() {
        return initialRetryBackoffSeconds;
    }

    public void setInitialRetryBackoffSeconds(int initialRetryBackoffSeconds) {
        this.initialRetryBackoffSeconds = initialRetryBackoffSeconds;
    }

    public int getMaximumRetryBackoffSeconds() {
        return maximumRetryBackoffSeconds;
    }

    public void setMaximumRetryBackoffSeconds(int maximumRetryBackoffSeconds) {
        this.maximumRetryBackoffSeconds = maximumRetryBackoffSeconds;
    }

    @AssertTrue(message = "Invitation email configuration is invalid for the selected mode")
    public boolean isConfigurationConsistent() {
        if (mode == null
                || connectionTimeoutSeconds >= requestTimeoutSeconds
                || leaseDurationSeconds < requestTimeoutSeconds * 3L
                || initialRetryBackoffSeconds > maximumRetryBackoffSeconds
                || !isValidAcceptancePath()) {
            return false;
        }
        if (mode == InvitationEmailDeliveryMode.DISABLED) {
            return !workerEnabled && !liveDeliveryOptIn;
        }
        if (!isValidApiKey()
                || !isValidEmail(senderEmail)
                || senderName == null
                || senderName.isBlank()
                || senderName.length() > 100
                || containsControlCharacter(senderName)
                || !isValidApplicationBaseUrl()) {
            return false;
        }
        if (mode == InvitationEmailDeliveryMode.RESEND_TEST) {
            return !liveDeliveryOptIn
                    && RESEND_TEST_RECIPIENT.equals(approvedTestRecipient);
        }
        return mode == InvitationEmailDeliveryMode.RESEND_LIVE
                && liveDeliveryOptIn
                && acceptanceFlowEnabled
                && "https".equalsIgnoreCase(applicationBaseUrl.getScheme());
    }

    private boolean isValidApiKey() {
        return resendApiKey != null
                && !resendApiKey.isBlank()
                && resendApiKey.length() <= 512
                && resendApiKey.indexOf('\r') < 0
                && resendApiKey.indexOf('\n') < 0;
    }

    private boolean isValidApplicationBaseUrl() {
        if (applicationBaseUrl == null
                || !applicationBaseUrl.isAbsolute()
                || applicationBaseUrl.getHost() == null
                || applicationBaseUrl.getUserInfo() != null
                || applicationBaseUrl.getQuery() != null
                || applicationBaseUrl.getFragment() != null) {
            return false;
        }
        String scheme = applicationBaseUrl.getScheme();
        return "https".equalsIgnoreCase(scheme)
                || ("http".equalsIgnoreCase(scheme)
                && mode == InvitationEmailDeliveryMode.RESEND_TEST
                && "localhost".equalsIgnoreCase(applicationBaseUrl.getHost()));
    }

    private boolean isValidAcceptancePath() {
        return acceptancePath != null
                && acceptancePath.startsWith("/")
                && !acceptancePath.contains("..")
                && !acceptancePath.contains("?")
                && !acceptancePath.contains("#");
    }

    private static boolean isValidEmail(String email) {
        return email != null && EMAIL_PATTERN.matcher(email).matches();
    }

    private static boolean containsControlCharacter(String value) {
        return value.chars().anyMatch(Character::isISOControl);
    }
}
