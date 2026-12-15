package com.teamos.auth.service;

import com.teamos.auth.exception.PasswordChangeException;
import com.teamos.security.TeamOsPrincipal;
import com.teamos.user.entity.User;
import com.teamos.user.repository.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.session.SessionInformation;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Service
public class PasswordChangeService {

    private static final int MIN_PASSWORD_CODE_POINTS = 12;
    private static final int MAX_BCRYPT_PASSWORD_BYTES = 72;
    private static final int MAX_FAILED_ATTEMPTS = 5;
    private static final int MAX_TRACKED_USERS = 10_000;
    private static final long ATTEMPT_WINDOW_MILLIS = Duration.ofMinutes(15).toMillis();

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final SessionRegistry sessionRegistry;
    private final Map<UUID, FailureWindow> failedAttempts = new HashMap<>();
    private final Object[] userLocks = createUserLocks();
    private long lastPrunedAtMillis;

    public PasswordChangeService(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            SessionRegistry sessionRegistry
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.sessionRegistry = sessionRegistry;
    }

    @Transactional
    public void changePassword(
            UUID userId,
            String currentPassword,
            String newPassword,
            String currentSessionId
    ) {
        Objects.requireNonNull(currentSessionId, "Current session ID must not be null");
        validateNewPassword(newPassword);
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new PasswordChangeException(
                        HttpStatus.UNAUTHORIZED,
                        "The authenticated account is unavailable. Sign in again."
                ));

        synchronized (lockFor(userId)) {
            assertAllowed(userId);
            String currentHash = userRepository.findCredentialsById(userId)
                    .map(credentials -> credentials.getPasswordHash())
                    .orElseThrow(() -> new PasswordChangeException(
                            HttpStatus.UNAUTHORIZED,
                            "The authenticated account is unavailable. Sign in again."
                    ));

            if (currentPassword.getBytes(StandardCharsets.UTF_8).length > MAX_BCRYPT_PASSWORD_BYTES
                    || !passwordEncoder.matches(currentPassword, currentHash)) {
                recordFailure(userId);
                throw new PasswordChangeException(HttpStatus.BAD_REQUEST, "Current password is incorrect.");
            }
            if (passwordEncoder.matches(newPassword, currentHash)) {
                throw new PasswordChangeException(
                        HttpStatus.BAD_REQUEST,
                        "Choose a new password that differs from your current password."
                );
            }

            user.changePasswordHash(passwordEncoder.encode(newPassword));
            userRepository.save(user);
            clearFailures(userId);
            expireOtherSessionsAfterCommit(userId, currentSessionId);
        }
    }

    private void expireOtherSessionsAfterCommit(UUID userId, String currentSessionId) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                for (SessionInformation session : sessionRegistry.getAllSessions(
                        new TeamOsPrincipal(userId, null, null),
                        false
                )) {
                    if (!session.getSessionId().equals(currentSessionId)) {
                        session.expireNow();
                    }
                }
            }
        });
    }

    private static void validateNewPassword(String newPassword) {
        if (newPassword == null
                || newPassword.codePointCount(0, newPassword.length()) < MIN_PASSWORD_CODE_POINTS
                || newPassword.getBytes(StandardCharsets.UTF_8).length > MAX_BCRYPT_PASSWORD_BYTES) {
            throw new PasswordChangeException(
                    HttpStatus.BAD_REQUEST,
                    "New password must contain at least 12 characters and no more than 72 UTF-8 bytes."
            );
        }
    }

    private synchronized void assertAllowed(UUID userId) {
        long now = System.currentTimeMillis();
        FailureWindow window = failedAttempts.get(userId);
        if (window != null && now - window.startedAtMillis() >= ATTEMPT_WINDOW_MILLIS) {
            failedAttempts.remove(userId);
            window = null;
        }
        if (now - lastPrunedAtMillis >= Duration.ofMinutes(1).toMillis()) {
            pruneExpired(now);
            lastPrunedAtMillis = now;
        }
        if (window != null && now - window.startedAtMillis() < ATTEMPT_WINDOW_MILLIS
                && window.failures() >= MAX_FAILED_ATTEMPTS) {
            throw new PasswordChangeException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "Too many unsuccessful password changes. Try again in 15 minutes."
            );
        }
    }

    private synchronized void recordFailure(UUID userId) {
        long now = System.currentTimeMillis();
        FailureWindow window = failedAttempts.get(userId);
        if (window == null || now - window.startedAtMillis() >= ATTEMPT_WINDOW_MILLIS) {
            if (failedAttempts.size() >= MAX_TRACKED_USERS) {
                pruneExpired(now);
                lastPrunedAtMillis = now;
            }
            if (failedAttempts.size() >= MAX_TRACKED_USERS && !failedAttempts.containsKey(userId)) {
                throw new PasswordChangeException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "Password changes are temporarily unavailable. Try again later."
                );
            }
            failedAttempts.put(userId, new FailureWindow(now, 1));
        } else {
            failedAttempts.put(userId, new FailureWindow(window.startedAtMillis(), window.failures() + 1));
        }
    }

    private synchronized void clearFailures(UUID userId) {
        failedAttempts.remove(userId);
    }

    private void pruneExpired(long now) {
        Iterator<FailureWindow> iterator = failedAttempts.values().iterator();
        while (iterator.hasNext()) {
            if (now - iterator.next().startedAtMillis() >= ATTEMPT_WINDOW_MILLIS) {
                iterator.remove();
            }
        }
    }

    private Object lockFor(UUID userId) {
        return userLocks[(userId.hashCode() & Integer.MAX_VALUE) % userLocks.length];
    }

    private static Object[] createUserLocks() {
        Object[] locks = new Object[64];
        for (int index = 0; index < locks.length; index++) {
            locks[index] = new Object();
        }
        return locks;
    }

    private record FailureWindow(long startedAtMillis, int failures) {
    }
}
