package com.novaris.lifesimulator.service;

import java.math.BigDecimal;

import jakarta.transaction.Transactional;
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

import com.novaris.lifesimulator.dto.auth.AuthResponse;
import com.novaris.lifesimulator.dto.auth.ChangePasswordResponse;
import com.novaris.lifesimulator.dto.auth.LoginRequest;
import com.novaris.lifesimulator.dto.auth.RegisterRequest;
import com.novaris.lifesimulator.entity.User;
import com.novaris.lifesimulator.entity.UserPreferences;
import com.novaris.lifesimulator.entity.UserProfile;
import com.novaris.lifesimulator.exception.ApiException;
import com.novaris.lifesimulator.repository.UserPreferencesRepository;
import com.novaris.lifesimulator.repository.UserProfileRepository;
import com.novaris.lifesimulator.repository.UserRepository;
import com.novaris.lifesimulator.security.CurrentUserService;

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

	public AuthService(UserRepository userRepository, UserProfileRepository profileRepository,
			UserPreferencesRepository preferencesRepository, PasswordEncoder passwordEncoder,
			AuthenticationManager authenticationManager, SecurityContextRepository securityContextRepository,
			SessionAuthenticationStrategy sessionAuthenticationStrategy,
			AuditLogService auditLogService, CurrentUserService currentUser) {
		this.userRepository = userRepository;
		this.profileRepository = profileRepository;
		this.preferencesRepository = preferencesRepository;
		this.passwordEncoder = passwordEncoder;
		this.authenticationManager = authenticationManager;
		this.securityContextRepository = securityContextRepository;
		this.sessionAuthenticationStrategy = sessionAuthenticationStrategy;
		this.auditLogService = auditLogService;
		this.currentUser = currentUser;
	}

	@Transactional
	public AuthResponse register(RegisterRequest request) {
		String email = normalizeEmail(request.email());
		if (userRepository.existsByEmail(email)) {
			throw new ApiException(HttpStatus.CONFLICT, "EMAIL_ALREADY_REGISTERED", "Unable to register this account.");
		}
		User user = userRepository.save(new User(email, passwordEncoder.encode(request.password()), "PERSONAL"));
		profileRepository.save(new UserProfile(user, request.fullName().trim()));
		preferencesRepository.save(new UserPreferences(user, "light", "English", true,
				new BigDecimal("40.00"), BigDecimal.ZERO));
		
		// Audit log for registration
		auditLogService.createForUser("USER_REGISTERED", user);
		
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