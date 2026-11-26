package com.novaris.lifesimulator.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.novaris.lifesimulator.dto.recovery.RecoverySessionData;
import com.novaris.lifesimulator.dto.recovery.RecoveryVerifyRequest;
import com.novaris.lifesimulator.dto.recovery.RecoveryVerifyResponse;
import com.novaris.lifesimulator.dto.recovery.ResetPasswordRequest;
import com.novaris.lifesimulator.dto.security.SecurityQuestionAnswer;
import com.novaris.lifesimulator.entity.PasswordResetToken;
import com.novaris.lifesimulator.entity.User;
import com.novaris.lifesimulator.entity.UserSecurityQuestion;
import com.novaris.lifesimulator.exception.ApiException;
import com.novaris.lifesimulator.repository.PasswordResetTokenRepository;
import com.novaris.lifesimulator.repository.UserRepository;
import com.novaris.lifesimulator.repository.UserSecurityQuestionRepository;
import com.novaris.lifesimulator.security.RecoveryRateLimiter;
import com.novaris.lifesimulator.security.UserSessionManager;

@ExtendWith(MockitoExtension.class)
class PasswordRecoveryServiceTests {

	@Mock
	private UserRepository userRepository;
	@Mock
	private UserSecurityQuestionRepository securityQuestionRepository;
	@Mock
	private PasswordResetTokenRepository tokenRepository;
	@Mock
	private AuditLogService auditLogService;
	@Mock
	private RecoveryRateLimiter rateLimiter;
	@Mock
	private UserSessionManager userSessionManager;
	@Mock
	private PasswordResetToken token;
	@Mock
	private User user;

	private PasswordEncoder passwordEncoder;
	private PasswordRecoveryService service;

	@BeforeEach
	void setUp() {
		passwordEncoder = new BCryptPasswordEncoder();
		service = new PasswordRecoveryService(userRepository, securityQuestionRepository, tokenRepository,
				passwordEncoder, auditLogService, rateLimiter, userSessionManager);
	}

	@Test
	void resetHashesSubmittedTokenBeforeLookupAndInvalidatesOtherTokens() {
		String rawToken = "secure-reset-token";
		String[] storedHash = new String[1];
		when(tokenRepository.findByTokenHashAndUsedAtIsNull(anyString())).thenAnswer(invocation -> {
			String hash = invocation.getArgument(0);
			assertNotEquals(rawToken, hash);
			storedHash[0] = hash;
			return Optional.of(token);
		});
		when(token.getTokenHash()).thenAnswer(invocation -> storedHash[0]);
		when(token.getExpiresAt()).thenReturn(Instant.now().plusSeconds(60));
		when(token.getUser()).thenReturn(user);
		when(user.getId()).thenReturn(UUID.randomUUID());
		when(user.getEmail()).thenReturn("user@example.com");

		service.resetPassword(new ResetPasswordRequest(rawToken, "new-password-long-enough"));

		verify(tokenRepository).saveAndFlush(token);
		verify(tokenRepository).deleteByUser_IdAndUsedAtIsNull(user.getId());
		verify(userSessionManager).invalidateAllSessionsForUser("user@example.com");
		verify(auditLogService).createForUser("PASSWORD_RECOVERY_COMPLETED", user);
	}

	@Test
	void expiredTokenDoesNotChangePassword() {
		String[] storedHash = new String[1];
		when(tokenRepository.findByTokenHashAndUsedAtIsNull(anyString())).thenAnswer(invocation -> {
			storedHash[0] = invocation.getArgument(0);
			return Optional.of(token);
		});
		when(token.getTokenHash()).thenAnswer(invocation -> storedHash[0]);
		when(token.getExpiresAt()).thenReturn(Instant.now().minusSeconds(1));

		ApiException exception = assertThrows(ApiException.class,
				() -> service.resetPassword(new ResetPasswordRequest("secure-reset-token", "new-password-long-enough")));
		assertEquals("EXPIRED_TOKEN", exception.getCode());

		verify(userRepository, never()).save(any());
		verify(tokenRepository, never()).saveAndFlush(any());
	}

	@Test
	void alreadyConsumedTokenCannotBeReused() {
		when(tokenRepository.findByTokenHashAndUsedAtIsNull(anyString())).thenReturn(Optional.empty());

		ApiException exception = assertThrows(ApiException.class,
				() -> service.resetPassword(new ResetPasswordRequest("consumed-reset-token", "new-password-long-enough")));
		assertEquals("INVALID_TOKEN", exception.getCode());

		verify(userRepository, never()).save(any());
		verify(tokenRepository, never()).saveAndFlush(any());
		verify(auditLogService, never()).createForUser(any(), any());
	}

	@Test
	void verifyAnswersRecordsFailedAttemptWhenAnswersDoNotMatch() {
		UUID userId = UUID.randomUUID();
		String email = "testuser@example.com";
		String sessionToken = "valid-recovery-session-token";

		MockHttpSession session = new MockHttpSession();
		session.setAttribute(sessionToken, new RecoverySessionData(userId, false, email));

		when(userRepository.findById(userId)).thenReturn(Optional.of(user));
		when(user.getId()).thenReturn(userId);

		// 3 configured questions in database
		UserSecurityQuestion q1 = new UserSecurityQuestion();
		q1.setQuestionNumber((short) 1);
		q1.setQuestionId("first_school");
		q1.setAnswerHash(passwordEncoder.encode("correct school"));

		UserSecurityQuestion q2 = new UserSecurityQuestion();
		q2.setQuestionNumber((short) 2);
		q2.setQuestionId("first_pet");
		q2.setAnswerHash(passwordEncoder.encode("correct pet"));

		UserSecurityQuestion q3 = new UserSecurityQuestion();
		q3.setQuestionNumber((short) 3);
		q3.setQuestionId("childhood_city");
		q3.setAnswerHash(passwordEncoder.encode("correct city"));

		when(securityQuestionRepository.findByUser_IdOrderByQuestionNumber(userId))
				.thenReturn(List.of(q1, q2, q3));

		// Submit wrong answer for first question
		var answers = List.of(
				new RecoveryVerifyRequest.Answer("first_school", "wrong school"),
				new RecoveryVerifyRequest.Answer("first_pet", "correct pet"),
				new RecoveryVerifyRequest.Answer("childhood_city", "correct city")
		);

		RecoveryVerifyRequest request = new RecoveryVerifyRequest(sessionToken, answers);

		ApiException ex = assertThrows(ApiException.class, () -> service.verifyAnswers(request, session, "10.0.0.1"));
		assertEquals("INVALID_ANSWER", ex.getCode());

		// Invariant: Failed attempt must be recorded under the normalized email
		verify(rateLimiter).recordFailedAttempt(email);
		verify(rateLimiter, never()).authorizeRecoverySuccess(anyString());
	}

	@Test
	void verifyAnswersRecordsFailedAttemptForSyntheticSession() {
		String email = "nonexistent@example.com";
		String sessionToken = "synthetic-recovery-session";

		MockHttpSession session = new MockHttpSession();
		session.setAttribute(sessionToken, new RecoverySessionData(null, true, email));

		var answers = List.of(
				new RecoveryVerifyRequest.Answer("first_school", "some answer"),
				new RecoveryVerifyRequest.Answer("first_pet", "some answer"),
				new RecoveryVerifyRequest.Answer("childhood_city", "some answer")
		);

		RecoveryVerifyRequest request = new RecoveryVerifyRequest(sessionToken, answers);

		ApiException ex = assertThrows(ApiException.class, () -> service.verifyAnswers(request, session, "10.0.0.1"));
		assertEquals("INVALID_ANSWER", ex.getCode());

		// Invariant: Synthetic sessions must record failed attempt to prevent timing and enumeration probing
		verify(rateLimiter).recordFailedAttempt(email);
		verify(rateLimiter, never()).authorizeRecoverySuccess(anyString());
	}

	@Test
	void verifyAnswersAuthorizesRecoverySuccessWhenAllAnswersMatch() {
		UUID userId = UUID.randomUUID();
		String email = "legituser@example.com";
		String sessionToken = "valid-session-matching";

		MockHttpSession session = new MockHttpSession();
		session.setAttribute(sessionToken, new RecoverySessionData(userId, false, email));

		when(userRepository.findById(userId)).thenReturn(Optional.of(user));
		when(user.getId()).thenReturn(userId);

		UserSecurityQuestion q1 = new UserSecurityQuestion();
		q1.setQuestionNumber((short) 1);
		q1.setQuestionId("first_school");
		q1.setAnswerHash(passwordEncoder.encode("oak creek"));

		UserSecurityQuestion q2 = new UserSecurityQuestion();
		q2.setQuestionNumber((short) 2);
		q2.setQuestionId("first_pet");
		q2.setAnswerHash(passwordEncoder.encode("barnaby"));

		UserSecurityQuestion q3 = new UserSecurityQuestion();
		q3.setQuestionNumber((short) 3);
		q3.setQuestionId("childhood_city");
		q3.setAnswerHash(passwordEncoder.encode("seattle"));

		when(securityQuestionRepository.findByUser_IdOrderByQuestionNumber(userId))
				.thenReturn(List.of(q1, q2, q3));

		var answers = List.of(
				new RecoveryVerifyRequest.Answer("first_school", "Oak Creek"),
				new RecoveryVerifyRequest.Answer("first_pet", "Barnaby"),
				new RecoveryVerifyRequest.Answer("childhood_city", "Seattle")
		);

		RecoveryVerifyRequest request = new RecoveryVerifyRequest(sessionToken, answers);

		RecoveryVerifyResponse response = service.verifyAnswers(request, session, "10.0.0.1");

		assertNotNull(response);
		assertNotNull(response.resetToken());

		// Invariant: Must authorize success (resetting failed attempts under row lock)
		verify(rateLimiter).authorizeRecoverySuccess(email);
		verify(rateLimiter, never()).recordFailedAttempt(anyString());

		// Invariant: Must persist single-use reset token
		verify(tokenRepository).save(any(PasswordResetToken.class));
		verify(auditLogService).createForUser("PASSWORD_RECOVERY_VERIFIED", user);
	}

	@Test
	void verifyAnswersTreatsMismatchedQuestionIdAsIncorrectAnswerForRealAccount() {
		UUID userId = UUID.randomUUID();
		String email = "mismatch@example.com";
		String sessionToken = "mismatch-session-token";

		MockHttpSession session = new MockHttpSession();
		session.setAttribute(sessionToken, new RecoverySessionData(userId, false, email));
		stubThreeStoredQuestions(userId);

		// The second answer carries a question ID that is not the one stored for this account.
		RecoveryVerifyRequest request = new RecoveryVerifyRequest(sessionToken, List.of(
				new RecoveryVerifyRequest.Answer("first_school", "oak creek"),
				new RecoveryVerifyRequest.Answer("favorite_book", "barnaby"),
				new RecoveryVerifyRequest.Answer("childhood_city", "seattle")));

		ApiException ex = assertThrows(ApiException.class, () -> service.verifyAnswers(request, session, "10.0.0.1"));

		assertEquals("INVALID_ANSWER", ex.getCode());
		assertEquals("Incorrect answer.", ex.getMessage());
		assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
		verify(rateLimiter).recordFailedAttempt(email);
		verify(rateLimiter, never()).authorizeRecoverySuccess(anyString());
		verify(tokenRepository, never()).save(any());
	}

	@Test
	void mismatchedQuestionIdFailsIdenticallyForRealAndNonexistentAccounts() {
		UUID userId = UUID.randomUUID();
		stubThreeStoredQuestions(userId);

		MockHttpSession realSession = new MockHttpSession();
		realSession.setAttribute("real-token", new RecoverySessionData(userId, false, "real@example.com"));
		MockHttpSession ghostSession = new MockHttpSession();
		ghostSession.setAttribute("ghost-token", new RecoverySessionData(null, true, "ghost@example.com"));

		var mismatchedAnswers = List.of(
				new RecoveryVerifyRequest.Answer("favorite_book", "oak creek"),
				new RecoveryVerifyRequest.Answer("dream_job", "barnaby"),
				new RecoveryVerifyRequest.Answer("mother_maiden_name", "seattle"));

		ApiException real = assertThrows(ApiException.class,
				() -> service.verifyAnswers(new RecoveryVerifyRequest("real-token", mismatchedAnswers), realSession, "10.0.0.1"));
		ApiException ghost = assertThrows(ApiException.class,
				() -> service.verifyAnswers(new RecoveryVerifyRequest("ghost-token", mismatchedAnswers), ghostSession, "10.0.0.2"));

		assertEquals(ghost.getStatus(), real.getStatus());
		assertEquals(ghost.getCode(), real.getCode());
		assertEquals(ghost.getMessage(), real.getMessage());
		assertEquals("INVALID_ANSWER", real.getCode());
	}

	private void stubThreeStoredQuestions(UUID userId) {
		when(userRepository.findById(userId)).thenReturn(Optional.of(user));
		when(user.getId()).thenReturn(userId);
		when(securityQuestionRepository.findByUser_IdOrderByQuestionNumber(userId)).thenReturn(List.of(
				storedQuestion(1, "first_school", "oak creek"),
				storedQuestion(2, "first_pet", "barnaby"),
				storedQuestion(3, "childhood_city", "seattle")));
	}

	private UserSecurityQuestion storedQuestion(int number, String questionId, String answer) {
		UserSecurityQuestion question = new UserSecurityQuestion();
		question.setQuestionNumber((short) number);
		question.setQuestionId(questionId);
		question.setAnswerHash(passwordEncoder.encode(answer));
		return question;
	}
}
