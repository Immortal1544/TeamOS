package com.teamos.user.service;

import com.teamos.user.entity.User;
import com.teamos.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EmptySource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @Mock
    private UserRepository userRepository;

    @InjectMocks
    private UserService userService;

    @Test
    void findByEmailNormalizesInputAndReturnsFoundUser() {
        User user = org.mockito.Mockito.mock(User.class);
        when(userRepository.findByEmailIgnoreCase("user@example.com"))
                .thenReturn(Optional.of(user));

        Optional<User> result = userService.findByEmail("  User@Example.com \t");

        assertTrue(result.isPresent());
        assertEquals(user, result.orElseThrow());
        verify(userRepository).findByEmailIgnoreCase("user@example.com");
        verifyNoMoreInteractions(userRepository);
    }

    @Test
    void findByEmailReturnsEmptyOptionalWhenUserIsNotFound() {
        when(userRepository.findByEmailIgnoreCase("missing@example.com"))
                .thenReturn(Optional.empty());

        Optional<User> result = userService.findByEmail("missing@example.com");

        assertTrue(result.isEmpty());
        verify(userRepository).findByEmailIgnoreCase("missing@example.com");
        verifyNoMoreInteractions(userRepository);
    }

    @Test
    void existsByEmailNormalizesInputAndReturnsTrue() {
        when(userRepository.existsByEmailIgnoreCase("user@example.com"))
                .thenReturn(true);

        assertTrue(userService.existsByEmail(" User@Example.com "));
        verify(userRepository).existsByEmailIgnoreCase("user@example.com");
        verifyNoMoreInteractions(userRepository);
    }

    @Test
    void existsByEmailReturnsFalse() {
        when(userRepository.existsByEmailIgnoreCase("missing@example.com"))
                .thenReturn(false);

        assertFalse(userService.existsByEmail("missing@example.com"));
        verify(userRepository).existsByEmailIgnoreCase("missing@example.com");
        verifyNoMoreInteractions(userRepository);
    }

    @ParameterizedTest
    @NullSource
    @EmptySource
    @ValueSource(strings = {"   ", "\t\n"})
    void findByEmailRejectsNullOrBlankInput(String email) {
        assertThrows(IllegalArgumentException.class, () -> userService.findByEmail(email));
        verifyNoInteractions(userRepository);
    }

    @ParameterizedTest
    @NullSource
    @EmptySource
    @ValueSource(strings = {"   ", "\t\n"})
    void existsByEmailRejectsNullOrBlankInput(String email) {
        assertThrows(IllegalArgumentException.class, () -> userService.existsByEmail(email));
        verifyNoInteractions(userRepository);
    }
}
