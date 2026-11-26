package com.teamos.user.repository;

import com.teamos.config.PostgreSqlTestContainerConfiguration;
import com.teamos.user.entity.User;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@Import(PostgreSqlTestContainerConfiguration.class)
@Transactional
class UserRepositoryTest {

    private final UserRepository userRepository;
    private final EntityManager entityManager;

    @Autowired
    UserRepositoryTest(UserRepository userRepository, EntityManager entityManager) {
        this.userRepository = userRepository;
        this.entityManager = entityManager;
    }

    @Test
    void saveFindExistsAndDeleteUser() {
        User user = BeanUtils.instantiateClass(User.class);
        String email = "integration-" + UUID.randomUUID() + "@example.com";

        ReflectionTestUtils.setField(user, "email", email);
        ReflectionTestUtils.setField(user, "passwordHash", "test-password-hash");

        User savedUser = userRepository.save(user);
        entityManager.flush();
        entityManager.refresh(savedUser);

        assertNotNull(savedUser.getCreatedAt());
        assertNotNull(savedUser.getUpdatedAt());
        var createdAtBeforeUpdate = savedUser.getCreatedAt();
        var updatedAtBeforeUpdate = savedUser.getUpdatedAt();

        String updatedEmail = "integration-updated-" + UUID.randomUUID() + "@example.com";
        ReflectionTestUtils.setField(savedUser, "email", updatedEmail);
        entityManager.flush();
        entityManager.refresh(savedUser);

        assertEquals(createdAtBeforeUpdate, savedUser.getCreatedAt());
        assertTrue(savedUser.getUpdatedAt().isAfter(updatedAtBeforeUpdate));

        entityManager.clear();

        UUID userId = savedUser.getId();
        User retrievedUser = userRepository.findById(userId).orElseThrow();

        assertEquals(userId, retrievedUser.getId());
        assertEquals(updatedEmail, retrievedUser.getEmail());
        assertTrue(userRepository.existsById(userId));

        userRepository.deleteById(userId);
        entityManager.flush();

        assertFalse(userRepository.existsById(userId));
    }
}
