package com.novaris.lifesimulator.service;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.novaris.lifesimulator.dto.recovery.RecoverySessionData;
import com.novaris.lifesimulator.dto.recovery.RecoveryStartRequest;
import com.novaris.lifesimulator.dto.recovery.RecoveryStartResponse;
import com.novaris.lifesimulator.dto.recovery.RecoveryVerifyRequest;
import com.novaris.lifesimulator.dto.recovery.RecoveryVerifyResponse;
import com.novaris.lifesimulator.dto.recovery.ResetPasswordRequest;
import com.novaris.lifesimulator.dto.recovery.ResetPasswordResponse;
import com.novaris.lifesimulator.entity.PasswordResetToken;
import com.novaris.lifesimulator.entity.User;
import com.novaris.lifesimulator.entity.UserSecurityQuestion;
import com.novaris.lifesimulator.exception.ApiException;
import com.novaris.lifesimulator.repository.PasswordResetTokenRepository;
import com.novaris.lifesimulator.repository.UserRepository;
import com.novaris.lifesimulator.repository.UserSecurityQuestionRepository;
import com.novaris.lifesimulator.security.RecoveryRateLimiter;
import com.novaris.lifesimulator.security.SecurityQuestionCatalog;
import com.novaris.lifesimulator.security.UserSessionManager;

@Service
public class PasswordRecoveryService {

	private static final SecureRandom RANDOM = new SecureRandom();
	private static final int TOKEN_LENGTH = 32;
	private static final long TOKEN_EXPIRY_MINUTES = 30;

	private final UserRepository userRepository;
	private final UserSecurityQuestionRepository securityQuestionRepository;
	private final PasswordResetTokenRepository tokenRepository;
	private final PasswordEncoder passwordEncoder;
	private final AuditLogService auditLogService;
	private final RecoveryRateLimiter rateLimiter;
	private final UserSessionManager userSessionManager;
	private final String[] dummyBcryptHashes;

	public PasswordRecoveryService(UserRepository userRepository,
			UserSecurityQuestionRepository securityQuestionRepository,
			PasswordResetTokenRepository tokenRepository,
			PasswordEncoder passwordEncoder,
			AuditLogService auditLogService) {
		this(userRepository, securityQuestionRepository, tokenRepository, passwordEncoder, auditLogService, null, null);
	}

	@Autowired
	public PasswordRecoveryService(UserRepository userRepository,
			UserSecurityQuestionRepository securityQuestionRepository,
			PasswordResetTokenRepository tokenRepository,
			PasswordEncoder passwordEncoder,
			AuditLogService auditLogService,
			RecoveryRateLimiter rateLimiter,
			UserSessionManager userSessionManager) {
		this.userRepository = userRepository;
		this.securityQuestionRepository = securityQuestionRepository;
		this.tokenRepository = tokenRepository;
		this.passwordEncoder = passwordEncoder;
		this.auditLogService = auditLogService;
		this.rateLimiter = rateLimiter;
		this.userSessionManager = userSessionManager;
		this.dummyBcryptHashes = initDummyBcryptHashes(passwordEncoder);
	}

	public RecoveryStartResponse startRecovery(RecoveryStartRequest request, HttpSession session) {
		return startRecovery(request, session, null);
	}

	/**
	 * Initiates the password recovery flow.
	 * Protects against account enumeration: both existing and nonexistent accounts
	 * receive a valid-looking recovery session and exactly three security questions.
	 */
	public RecoveryStartResponse startRecovery(RecoveryStartRequest request, HttpSession session, String clientIp) {
		if (rateLimiter != null && clientIp != null) {
			rateLimiter.checkAndRecordIp(clientIp);
		}

		String normalizedEmail = request.accountIdentifier().trim().toLowerCase(Locale.ROOT);

		if (rateLimiter != null) {
			rateLimiter.checkIdentifierLockout(normalizedEmail);
		}

		// Look up user by email
		User user = userRepository.findByEmail(normalizedEmail).orElse(null);

		// Get configured questions for this user
		List<UserSecurityQuestion> questions = (user != null)
				? securityQuestionRepository.findByUser_IdOrderByQuestionNumber(user.getId())
				: List.of();

		// Generate random session token
		byte[] sessionBytes = new byte[TOKEN_LENGTH];
		RANDOM.nextBytes(sessionBytes);
		String recoverySession = Base64.getUrlEncoder().withoutPadding().encodeToString(sessionBytes);

		// Real account with exactly three security questions configured
		if (user != null && questions.size() == 3) {
			List<RecoveryStartResponse.SecurityQuestion> questionList = questions.stream()
					.map(q -> new RecoveryStartResponse.SecurityQuestion(q.getQuestionId(), getQuestionText(q.getQuestionId())))
					.toList();

			RecoverySessionData sessionData = new RecoverySessionData(user.getId(), false, normalizedEmail);
			session.setAttribute(recoverySession, sessionData);
			auditLogService.createAnonymous("PASSWORD_RECOVERY_STARTED", null);
			return new RecoveryStartResponse(recoverySession, questionList);
		}

		// Nonexistent user or user without 3 questions: return deterministic decoy questions
		List<RecoveryStartResponse.SecurityQuestion> decoyQuestions = (rateLimiter != null)
				? rateLimiter.generateDecoyQuestions(normalizedEmail)
				: generateDefaultDecoys();

		RecoverySessionData syntheticData = new RecoverySessionData(null, true, normalizedEmail);
		session.setAttribute(recoverySession, syntheticData);
		auditLogService.createAnonymous("PASSWORD_RECOVERY_STARTED", null);
		return new RecoveryStartResponse(recoverySession, decoyQuestions);
	}

	public RecoveryVerifyResponse verifyAnswers(RecoveryVerifyRequest request, HttpSession session) {
		return verifyAnswers(request, session, null);
	}

	/**
	 * Verifies submitted security answers and issues a single-use password reset token.
	 * Implements single-attempt session consumption, persistent attempt tracking, temporary cooldown,
	 * and strict parity of BCrypt workloads (exactly 3 comparisons) across all paths to eliminate timing oracles.
	 */
	@Transactional
	public RecoveryVerifyResponse verifyAnswers(RecoveryVerifyRequest request, HttpSession session, String clientIp) {
		if (rateLimiter != null && clientIp != null) {
			rateLimiter.checkAndRecordIp(clientIp);
		}

		Object storedData = session.getAttribute(request.recoverySession());
		if (storedData == null) {
			throw new ApiException("INVALID_RECOVERY_SESSION", "Invalid recovery session.");
		}

		// Support both RecoverySessionData and legacy UUID session attributes
		RecoverySessionData sessionData;
		if (storedData instanceof RecoverySessionData data) {
			sessionData = data;
		} else if (storedData instanceof UUID legacyUserId) {
			sessionData = new RecoverySessionData(legacyUserId, false, "");
		} else {
			throw new ApiException("INVALID_RECOVERY_SESSION", "Invalid recovery session.");
		}

		// Single-attempt consumption: atomically consume the session before any verification logic
		if (!sessionData.tryConsume()) {
			session.removeAttribute(request.recoverySession());
			throw new ApiException("INVALID_RECOVERY_SESSION", "Invalid recovery session.");
		}
		session.removeAttribute(request.recoverySession());

		String normalizedEmail = sessionData.getNormalizedIdentifier();
		if (rateLimiter != null && !normalizedEmail.isBlank()) {
			rateLimiter.checkIdentifierLockout(normalizedEmail);
		}

		// Synthetic session path (nonexistent account): execute exactly 3 dummy BCrypt comparisons to balance timing
		if (sessionData.isSynthetic()) {
			for (int i = 0; i < 3; i++) {
				String candidate = (request.answers() != null && i < request.answers().size() && request.answers().get(i) != null)
						? normalizeAnswer(request.answers().get(i).answer())
						: "dummy_answer_" + i;
				passwordEncoder.matches(candidate, dummyBcryptHashes[i]);
			}
			if (rateLimiter != null && !normalizedEmail.isBlank()) {
				rateLimiter.recordFailedAttempt(normalizedEmail);
			}
			throw new ApiException("INVALID_ANSWER", "Incorrect answer.");
		}

		// Real account verification
		User user = userRepository.findById(sessionData.getUserId())
				.orElseThrow(() -> new ApiException("INVALID_RECOVERY_SESSION", "Invalid recovery session."));

		List<UserSecurityQuestion> storedQuestions = securityQuestionRepository
				.findByUser_IdOrderByQuestionNumber(user.getId());

		// Ensure exactly 3 dummy BCrypt operations run even if stored questions are misconfigured
		if (storedQuestions.size() != 3) {
			for (int i = 0; i < 3; i++) {
				passwordEncoder.matches("dummy_misconfigured_" + i, dummyBcryptHashes[i]);
			}
			if (rateLimiter != null && !normalizedEmail.isBlank()) {
				rateLimiter.recordFailedAttempt(normalizedEmail);
			}
			throw new ApiException("NOT_CONFIGURED", "Security questions not configured.");
		}

		// Ensure exactly 3 dummy BCrypt operations run even if client sends malformed answers list
		if (request.answers() == null || request.answers().size() != 3) {
			for (int i = 0; i < 3; i++) {
				passwordEncoder.matches("dummy_malformed_" + i, dummyBcryptHashes[i]);
			}
			if (rateLimiter != null && !normalizedEmail.isBlank()) {
				rateLimiter.recordFailedAttempt(normalizedEmail);
			}
			throw new ApiException("INVALID_ANSWER", "Incorrect answer.");
		}

		// Non-short-circuiting verification loop: evaluate all 3 questions unconditionally
		boolean allQuestionsValid = true;
		boolean allAnswersValid = true;

		for (int i = 0; i < 3; i++) {
			var stored = storedQuestions.get(i);
			var provided = request.answers().get(i);

			if (provided == null || !stored.getQuestionId().equals(provided.questionId())) {
				allQuestionsValid = false;
				passwordEncoder.matches(
						(provided != null && provided.answer() != null) ? normalizeAnswer(provided.answer()) : "dummy_qid_" + i,
						dummyBcryptHashes[i]);
			} else {
				boolean match = passwordEncoder.matches(
						normalizeAnswer(provided.answer()),
						stored.getAnswerHash());
				allAnswersValid &= match;
			}
		}

		// A mismatched question ID and a wrong answer must be indistinguishable to the caller, and
		// identical to the synthetic (nonexistent account) branch above, to avoid an enumeration oracle.
		if (!allQuestionsValid || !allAnswersValid) {
			if (rateLimiter != null && !normalizedEmail.isBlank()) {
				rateLimiter.recordFailedAttempt(normalizedEmail);
			}
			throw new ApiException("INVALID_ANSWER", "Incorrect answer.");
		}

		// Cooldown synchronization point: atomically re-check that no concurrent lockout committed before issuing token
		if (rateLimiter != null && !normalizedEmail.isBlank()) {
			rateLimiter.authorizeRecoverySuccess(normalizedEmail);
		}

		// Generate cryptographically secure reset token
		byte[] tokenBytes = new byte[TOKEN_LENGTH];
		RANDOM.nextBytes(tokenBytes);
		String rawToken = Base64.getUrlEncoder().withoutPadding().encodeToString(tokenBytes);
		String tokenHash = hashToken(rawToken);

		// Create and persist reset token
		PasswordResetToken token = new PasswordResetToken();
		token.setUser(user);
		token.setTokenHash(tokenHash);
		token.setExpiresAt(Instant.now().plusSeconds(TOKEN_EXPIRY_MINUTES * 60));
		tokenRepository.save(token);

		auditLogService.createForUser("PASSWORD_RECOVERY_VERIFIED", user);
		return new RecoveryVerifyResponse(rawToken);
	}

	/**
	 * Resets user password using a valid single-use reset token.
	 * Invalidates all active authenticated sessions across devices upon successful commit.
	 */
	@Transactional
	public ResetPasswordResponse resetPassword(ResetPasswordRequest request) {
		String tokenHash = hashToken(request.resetToken());
		PasswordResetToken token = tokenRepository.findByTokenHashAndUsedAtIsNull(tokenHash)
				.orElseThrow(() -> new ApiException("INVALID_TOKEN", "Invalid or expired reset token."));

		if (!MessageDigest.isEqual(tokenHash.getBytes(java.nio.charset.StandardCharsets.US_ASCII),
				token.getTokenHash().getBytes(java.nio.charset.StandardCharsets.US_ASCII))) {
			throw new ApiException("INVALID_TOKEN", "Invalid or expired reset token.");
		}

		// Check if token is expired
		if (token.getExpiresAt().isBefore(Instant.now())) {
			throw new ApiException("EXPIRED_TOKEN", "Reset token has expired.");
		}

		// Update user password
		User user = token.getUser();
		user.setPasswordHash(passwordEncoder.encode(request.newPassword()));
		userRepository.save(user);

		// Consume reset token and purge sibling unused tokens
		token.setUsedAt(Instant.now());
		tokenRepository.saveAndFlush(token);
		tokenRepository.deleteByUser_IdAndUsedAtIsNull(user.getId());

		// Invalidate all active sessions for this user across devices upon transaction commit
		if (userSessionManager != null) {
			if (TransactionSynchronizationManager.isActualTransactionActive()) {
				TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
					@Override
					public void afterCommit() {
						userSessionManager.invalidateAllSessionsForUser(user.getEmail());
					}
				});
			} else {
				userSessionManager.invalidateAllSessionsForUser(user.getEmail());
			}
		}

		auditLogService.createForUser("PASSWORD_RECOVERY_COMPLETED", user);
		return new ResetPasswordResponse("Password has been reset successfully.");
	}

	private String normalizeAnswer(String answer) {
		return (answer == null) ? "" : answer.trim().toLowerCase(Locale.ROOT);
	}

	private String hashToken(String rawToken) {
		try {
			return Base64.getUrlEncoder().withoutPadding()
					.encodeToString(MessageDigest.getInstance("SHA-256")
							.digest(rawToken.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
		} catch (NoSuchAlgorithmException exception) {
			throw new IllegalStateException("SHA-256 is unavailable.", exception);
		}
	}

	private String getQuestionText(String questionId) {
		return SecurityQuestionCatalog.getQuestionText(questionId);
	}

	private List<RecoveryStartResponse.SecurityQuestion> generateDefaultDecoys() {
		return List.of(
				new RecoveryStartResponse.SecurityQuestion("first_school", getQuestionText("first_school")),
				new RecoveryStartResponse.SecurityQuestion("first_pet", getQuestionText("first_pet")),
				new RecoveryStartResponse.SecurityQuestion("childhood_city", getQuestionText("childhood_city")));
	}

	private static String[] initDummyBcryptHashes(PasswordEncoder encoder) {
		if (encoder == null) {
			return new String[] { "", "", "" };
		}
		return new String[] {
				encoder.encode("ls_dummy_answer_0_init"),
				encoder.encode("ls_dummy_answer_1_init"),
				encoder.encode("ls_dummy_answer_2_init")
		};
	}
}
