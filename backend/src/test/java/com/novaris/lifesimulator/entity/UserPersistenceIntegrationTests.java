package com.novaris.lifesimulator.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.transaction.Transactional;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class UserPersistenceIntegrationTests {

	private static final String TEST_EMAIL = "user-persistence-" + "life-simulator@example.test";
	private static final String TEST_PASSWORD_HASH = "$2a$10$not-a-real-password-hash-for-testing-only";

	@PersistenceContext
	private EntityManager entityManager;

	@Test
	@Transactional
	void persistsReloadsAndCleansUpUser() {
		User user = new User();
		user.setEmail(TEST_EMAIL);
		user.setPasswordHash(TEST_PASSWORD_HASH);
		user.setAccountType("PERSONAL");

		entityManager.persist(user);
		try {
			entityManager.flush();

			UUID generatedId = user.getId();
			assertNotNull(generatedId);
			assertNotNull(user.getCreatedAt());
			assertNotNull(user.getUpdatedAt());
			assertNull(user.getDeletedAt());

			entityManager.clear();
			User reloaded = entityManager.find(User.class, generatedId);
			assertNotNull(reloaded);
			assertEquals(TEST_EMAIL, reloaded.getEmail());
			assertEquals("PERSONAL", reloaded.getAccountType());
			assertNotNull(reloaded.getCreatedAt());
			assertNotNull(reloaded.getUpdatedAt());
			assertEquals(TEST_PASSWORD_HASH, reloaded.getPasswordHash());
			assertNull(reloaded.getDeletedAt());

			entityManager.remove(reloaded);
			entityManager.flush();
		} finally {
			entityManager.clear();
		}
	}
}
