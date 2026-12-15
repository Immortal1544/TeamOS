package com.teamos.membership.crypto;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.LinkedHashMap;
import java.util.Map;

@ConfigurationProperties(prefix = "teamos.invitations.encryption")
public class InvitationEncryptionProperties {

    private String activeKeyId;
    private String activeKeyBase64;
    private Map<String, String> previousKeys = new LinkedHashMap<>();

    public String getActiveKeyId() {
        return activeKeyId;
    }

    public void setActiveKeyId(String activeKeyId) {
        this.activeKeyId = activeKeyId;
    }

    public String getActiveKeyBase64() {
        return activeKeyBase64;
    }

    public void setActiveKeyBase64(String activeKeyBase64) {
        this.activeKeyBase64 = activeKeyBase64;
    }

    public Map<String, String> getPreviousKeys() {
        return previousKeys;
    }

    public void setPreviousKeys(Map<String, String> previousKeys) {
        this.previousKeys = previousKeys == null
                ? new LinkedHashMap<>()
                : new LinkedHashMap<>(previousKeys);
    }
}
