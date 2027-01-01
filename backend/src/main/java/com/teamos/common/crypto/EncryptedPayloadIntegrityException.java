package com.teamos.common.crypto;

/**
 * A payload is malformed or failed authentication. GCM cannot tell apart tampered ciphertext,
 * a different context, and different key material configured under the same key ID.
 */
public class EncryptedPayloadIntegrityException extends IllegalArgumentException {

    public EncryptedPayloadIntegrityException(String message) {
        super(message);
    }
}
