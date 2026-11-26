package com.novaris.lifesimulator.service;

import java.math.BigDecimal;
import java.util.List;

import org.springframework.transaction.annotation.Transactional;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.novaris.lifesimulator.dto.auth.AuthResponse;
import com.novaris.lifesimulator.dto.auth.ChangePasswordResponse;
import com.novaris.lifesimulator.dto.auth.LoginRequest;
import com.novaris.lifesimulator.dto.auth.RegisterRequest;
import com.novaris.lifesimulator.dto.security.SecurityQuestionAnswer;
import com.novaris.lifesimulator.entity.User;
import com.novaris.lifesimulator.entity.UserPreferences;
import com.novaris.lifesimulator.entity.UserProfile;
import com.novaris.lifesimulator.exception.ApiException;
import com.novaris.lifesimulator.repository.UserPreferencesRepository;
import com.novaris.lifesimulator.repository.UserProfileRepository;
import com.novaris.lifesimulator.repository.UserRepository;
import com.novaris.lifesimulator.security.CurrentUserService;
import com.novaris.lifesimulator.security.UserSessionManager;

@Service
public class AuthService {

	private final UserRepository userRepository;
	private final UserProfileRepository profileRepository;
	private final UserPreferencesRepository preferencesRepository;
	private final PasswordEncoder passwordEncoder;
	private final AuthenticationManager authenticationManager;
	private final SecurityContextRepository securityContextRepository;
	private final SessionAuthenticationStrategy sessionAuthenticationStrategy;
	private final AuditLogService auditLogService;
	private final CurrentUserService currentUser;
	private final SecurityQuestionService securityQuestionService;
	private final UserSessionManager userSessionManager;

	public AuthService(UserRepository userRepository, UserProfileRepository profileRepository,
			UserPreferencesRepository preferencesRepository, PasswordEncoder passwordEncoder,
			AuthenticationManager authenticationManager, SecurityContextRepository securityContextRepository,
			SessionAuthenticationStrategy sessionAuthenticationStrategy,
			AuditLogService auditLogService, CurrentUserService currentUser,
			SecurityQuestionService securityQuestionService,
			UserSessionManager userSessionManager) {
		this.userRepository = userRepository;
		this.profileRepository = profileRepository;
		this.preferencesRepository = preferencesRepository;
		this.passwordEncoder = passwordEncoder;
		this.authenticationManager = authenticationManager;
		this.securityContextRepository = securityContextRepository;
		this.sessionAuthenticationStrategy = sessionAuthenticationStrategy;
		this.auditLogService = auditLogService;
		this.currentUser = currentUser;
		this.securityQuestionService = securityQuestionService;
		this.userSessionManager = userSessionManager;
	}

	@Transactional
	public AuthResponse register(RegisterRequest request) {
		// 1. Validate the registration request security questions
		List<SecurityQuestionAnswer> questionAnswers = request.securityQuestions() != null
				? request.securityQuestions().stream()
						.map(q -> new SecurityQuestionAnswer(q.questionId(), q.answer()))
						.toList()
				: null;
		securityQuestionService.validateQuestions(questionAnswers);

		// 2. Normalize and check the email
		String email = normalizeEmail(request.email());
		if (userRepository.existsByEmail(email)) {
			throw new ApiException(HttpStatus.CONFLICT, "EMAIL_ALREADY_REGISTERED", "Unable to register this account.");
		}

		// 3. Create and persist the user
		User user = userRepository.save(new User(email, passwordEncoder.encode(request.password()), "PERSONAL"));

		// 4. Persist the user profile
		profileRepository.save(new UserProfile(user, request.fullName().trim()));

		// 5. Persist user preferences
		preferencesRepository.save(new UserPreferences(user, "light", "English", true,
				new BigDecimal("40.00"), BigDecimal.ZERO));

		// 6 & 7. Normalize, BCrypt-hash, and persist the 3 UserSecurityQuestion records
		securityQuestionService.saveQuestionsForUser(user, questionAnswers);

		// 8. Persist the existing registration audit event
		auditLogService.createForUser("USER_REGISTERED", user);

		// 9. Commit transaction and return response
		return new AuthResponse(user.getId(), user.getEmail(), request.fullName().trim());
	}

	public AuthResponse login(LoginRequest request, HttpServletRequest servletRequest, HttpServletResponse servletResponse) {
		String email = normalizeEmail(request.email());
		Authentication authentication = authenticationManager.authenticate(
				new UsernamePasswordAuthenticationToken(email, request.password()));
		SecurityContext context = SecurityContextHolder.createEmptyContext();
		context.setAuthentication(authentication);
		sessionAuthenticationStrategy.onAuthentication(authentication, servletRequest, servletResponse);
		SecurityContextHolder.setContext(context);
		securityContextRepository.saveContext(context, servletRequest, servletResponse);
		User user = userRepository.findByEmail(email)
				.orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Invalid credentials."));
		String fullName = profileRepository.findByUserId(user.getId())
				.map(profile -> profile.getFullName()).orElse("");
		
		// Audit log for login
		auditLogService.createForUser("USER_LOGIN", user);
		
		return new AuthResponse(user.getId(), user.getEmail(), fullName);
	}

	@Transactional
	public ChangePasswordResponse changePassword(String currentPassword, String newPassword) {
		User user = currentUser.requireUser();
		
		// Verify current password
		if (!passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
			throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_PASSWORD", "Current password is incorrect.");
		}
		
		// Update password
		user.setPasswordHash(passwordEncoder.encode(newPassword));
		userRepository.save(user);

		// Invalidate all active sessions for this user so old sessions cannot continue accessing resources upon commit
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

		// Audit log for password change
		auditLogService.createForUser("PASSWORD_CHANGED", user);
		
		return new ChangePasswordResponse("Password changed successfully.");
	}

	@Transactional
	public void logout() {
		auditLogService.create("USER_LOGOUT");
	}

	private String normalizeEmail(String email) {
		return email.trim().toLowerCase();
	}
}
