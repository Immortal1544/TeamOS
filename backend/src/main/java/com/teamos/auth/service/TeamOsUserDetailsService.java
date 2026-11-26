package com.teamos.auth.service;

import com.teamos.user.repository.UserCredentialProjection;
import com.teamos.user.repository.UserRepository;
import com.teamos.user.util.EmailNormalizer;
import com.teamos.security.TeamOsPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TeamOsUserDetailsService implements UserDetailsService {

    private final UserRepository userRepository;

    public TeamOsUserDetailsService(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public UserDetails loadUserByUsername(String email) throws UsernameNotFoundException {
        final String normalizedEmail;
        try {
            normalizedEmail = EmailNormalizer.normalize(email);
        } catch (IllegalArgumentException exception) {
            throw new UsernameNotFoundException("Invalid credentials");
        }

        UserCredentialProjection credentials = userRepository.findCredentialsByEmail(normalizedEmail)
                .orElseThrow(() -> new UsernameNotFoundException("Invalid credentials"));

        return new TeamOsPrincipal(
                credentials.getId(),
                credentials.getEmail(),
                credentials.getPasswordHash()
        );
    }
}
