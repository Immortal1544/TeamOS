package com.teamos.user.repository;

import java.util.UUID;

public interface UserCredentialProjection {

    UUID getId();

    String getEmail();

    String getPasswordHash();
}
