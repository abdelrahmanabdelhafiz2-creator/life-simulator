package com.novaris.lifesimulator.service;

import java.security.SecureRandom;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import jakarta.servlet.http.HttpSession;
import jakarta.transaction.Transactional;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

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

	public PasswordRecoveryService(UserRepository userRepository,
			UserSecurityQuestionRepository securityQuestionRepository,
			PasswordResetTokenRepository tokenRepository,
			PasswordEncoder passwordEncoder,
			AuditLogService auditLogService) {
		this.userRepository = userRepository;
		this.securityQuestionRepository = securityQuestionRepository;
		this.tokenRepository = tokenRepository;
		this.passwordEncoder = passwordEncoder;
		this.auditLogService = auditLogService;
	}

	// Start recovery flow - return generic response for security
	public RecoveryStartResponse startRecovery(RecoveryStartRequest request, HttpSession session) {
		String accountIdentifier = request.accountIdentifier();
		
		// Look up user by email (case-insensitive)
		User user = userRepository.findByEmail(accountIdentifier.toLowerCase().trim())
				.orElse(null);
		
		// Always return success response to prevent account enumeration
		if (user == null) {
			return new RecoveryStartResponse(null, List.of());
		}
		
		// Get configured questions for this user
		List<UserSecurityQuestion> questions = securityQuestionRepository
				.findByUser_IdOrderByQuestionNumber(user.getId());
		
		// Check if user has configured exactly 3 questions
		if (questions.size() != 3) {
			return new RecoveryStartResponse(null, List.of());
		}
		
		// Return questions (without answers) to the frontend
		List<RecoveryStartResponse.SecurityQuestion> questionList = questions.stream()
				.map(q -> new RecoveryStartResponse.SecurityQuestion(q.getQuestionId(), getQuestionText(q.getQuestionId())))
				.toList();
		
		byte[] sessionBytes = new byte[TOKEN_LENGTH];
		RANDOM.nextBytes(sessionBytes);
		String recoverySession = Base64.getUrlEncoder().withoutPadding().encodeToString(sessionBytes);
		session.setAttribute(recoverySession, user.getId());
		return new RecoveryStartResponse(recoverySession, questionList);
	}
	
	// Verify answers and issue reset token
	@Transactional
	public RecoveryVerifyResponse verifyAnswers(RecoveryVerifyRequest request, HttpSession session) {
		Object storedUserId = session.getAttribute(request.recoverySession());
		if (!(storedUserId instanceof UUID userId)) {
			throw new ApiException("INVALID_RECOVERY_SESSION", "Invalid recovery session.");
		}
		User user = userRepository.findById(userId)
				.orElseThrow(() -> new ApiException("INVALID_RECOVERY_SESSION", "Invalid recovery session."));
		
		// Get stored questions
		List<UserSecurityQuestion> storedQuestions = securityQuestionRepository
				.findByUser_IdOrderByQuestionNumber(user.getId());
		
		if (storedQuestions.size() != 3) {
			throw new ApiException("NOT_CONFIGURED", "Security questions not configured.");
		}
		
		// Verify each answer
		for (int i = 0; i < 3; i++) {
			var stored = storedQuestions.get(i);
			var provided = request.answers().get(i);
			
			if (!stored.getQuestionId().equals(provided.questionId())) {
				throw new ApiException("INVALID_QUESTION", "Invalid question ID.");
			}
			
			if (!passwordEncoder.matches(normalizeAnswer(provided.answer()), stored.getAnswerHash())) {
				throw new ApiException("INVALID_ANSWER", "Incorrect answer.");
			}
		}
		
		// Generate secure reset token
		byte[] tokenBytes = new byte[TOKEN_LENGTH];
		RANDOM.nextBytes(tokenBytes);
		String rawToken = Base64.getUrlEncoder().withoutPadding().encodeToString(tokenBytes);
		String tokenHash = hashToken(rawToken);
		
		// Create and save token
		PasswordResetToken token = new PasswordResetToken();
		token.setUser(user);
		token.setTokenHash(tokenHash);
		token.setExpiresAt(Instant.now().plusSeconds(TOKEN_EXPIRY_MINUTES * 60));
		tokenRepository.save(token);
		session.removeAttribute(request.recoverySession());
		auditLogService.createForUser("PASSWORD_RECOVERY_VERIFIED", user);
		
		// Return raw token to frontend (it will be sent back for password reset)
		// In production, this would be returned via a secure channel
		return new RecoveryVerifyResponse(rawToken);
	}
	
	// Reset password using valid token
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
		
		// Mark token as used
		User user = token.getUser();
		user.setPasswordHash(passwordEncoder.encode(request.newPassword()));
		userRepository.save(user);
		token.setUsedAt(Instant.now());
		tokenRepository.saveAndFlush(token);
		tokenRepository.deleteByUser_IdAndUsedAtIsNull(user.getId());
		auditLogService.createForUser("PASSWORD_RECOVERY_COMPLETED", user);
		
		// Return success message
		return new ResetPasswordResponse("Password has been reset successfully.");
	}

	private String normalizeAnswer(String answer) {
		return answer.trim().toLowerCase(Locale.ROOT);
	}

	private String hashToken(String rawToken) {
		try {
			return Base64.getUrlEncoder().withoutPadding()
					.encodeToString(MessageDigest.getInstance("SHA-256")
							.digest(rawToken.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
		} catch (java.security.NoSuchAlgorithmException exception) {
			throw new IllegalStateException("SHA-256 is unavailable.", exception);
		}
	}
	
	// Get question text from question ID
	private String getQuestionText(String questionId) {
		return switch (questionId) {
			case "first_school" -> "What was the name of your first school?";
			case "favorite_teacher" -> "What was the name of your favorite teacher?";
			case "childhood_city" -> "What city did you grow up in?";
			case "first_job" -> "What was the name of your first job?";
			case "favorite_book" -> "What is your favorite book?";
			case "mother_maiden_name" -> "What is your mother's maiden name?";
			case "first_pet" -> "What was the name of your first pet?";
			case "favorite_restaurant" -> "What is your favorite restaurant?";
			case "childhood_friend" -> "What is the name of your childhood best friend?";
			case "dream_job" -> "What did you want to be when you grew up?";
			default -> "Security question";
		};
	}
}