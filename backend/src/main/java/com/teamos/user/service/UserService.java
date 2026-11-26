package com.teamos.user.service;

import com.teamos.user.entity.User;
import com.teamos.user.repository.UserRepository;
import com.teamos.user.util.EmailNormalizer;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

@Service
public class UserService {

    private final UserRepository userRepository;

    public UserService(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Transactional(readOnly = true)
    public Optional<User> findByEmail(String email) {
        return userRepository.findByEmailIgnoreCase(EmailNormalizer.normalize(email));
    }

    @Transactional(readOnly = true)
    public boolean existsByEmail(String email) {
        return userRepository.existsByEmailIgnoreCase(EmailNormalizer.normalize(email));
    }

    @Transactional
    public User createForRegistration(String email, String passwordHash) {
        String normalizedEmail = EmailNormalizer.normalize(email);
        if (passwordHash == null || passwordHash.isBlank() || passwordHash.length() > 255) {
            throw new IllegalArgumentException("Password hash is invalid");
        }
        return userRepository.saveAndFlush(
                User.createForRegistration(normalizedEmail, passwordHash)
        );
    }
}
