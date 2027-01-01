package com.teamos.common.crypto;

/**
 * The key that encrypted a payload is not in the configured key ring. The stored data may be
 * intact, so restoring the key can make it readable again.
 */
public class UnknownEncryptionKeyException extends IllegalArgumentException {

    public UnknownEncryptionKeyException(String message) {
        super(message);
    }
}
