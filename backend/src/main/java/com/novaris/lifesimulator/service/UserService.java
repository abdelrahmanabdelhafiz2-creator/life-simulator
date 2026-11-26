package com.novaris.lifesimulator.service;

import java.math.RoundingMode;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.novaris.lifesimulator.dto.user.DeleteAccountRequest;
import com.novaris.lifesimulator.dto.user.DeleteAccountResponse;
import com.novaris.lifesimulator.dto.user.PreferencesRequest;
import com.novaris.lifesimulator.dto.user.PreferencesResponse;
import com.novaris.lifesimulator.dto.user.ProfileResponse;
import com.novaris.lifesimulator.dto.user.ProfileUpdateRequest;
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
public class UserService {

	private static final Logger log = LoggerFactory.getLogger(UserService.class);

	private final CurrentUserService currentUser;
	private final UserRepository userRepository;
	private final UserProfileRepository profileRepository;
	private final UserPreferencesRepository preferencesRepository;
	private final PasswordEncoder passwordEncoder;
	private final AuditLogService auditLogService;
	private final UserSessionManager userSessionManager;

	public UserService(CurrentUserService currentUser, UserRepository userRepository,
			UserProfileRepository profileRepository, UserPreferencesRepository preferencesRepository,
			PasswordEncoder passwordEncoder, AuditLogService auditLogService,
			UserSessionManager userSessionManager) {
		this.currentUser = currentUser;
		this.userRepository = userRepository;
		this.profileRepository = profileRepository;
		this.preferencesRepository = preferencesRepository;
		this.passwordEncoder = passwordEncoder;
		this.auditLogService = auditLogService;
		this.userSessionManager = userSessionManager;
	}

	@Transactional(readOnly = true)
	public ProfileResponse profile() {
		var user = currentUser.requireUser();
		UserProfile profile = profileRepository.findByUserId(user.getId())
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PROFILE_NOT_FOUND", "Profile not found."));
		return new ProfileResponse(user.getId(), user.getEmail(), profile.getFullName(), profile.getPlanningFocus(),
				profile.getCreatedAt(), profile.getUpdatedAt());
	}

	@Transactional
	public ProfileResponse updateProfile(ProfileUpdateRequest request) {
		var user = currentUser.requireUser();
		UserProfile profile = profileRepository.findByUserId(user.getId())
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PROFILE_NOT_FOUND", "Profile not found."));
		profile.setFullName(request.fullName().trim());
		profile.setPlanningFocus(request.planningFocus() == null ? null : request.planningFocus().trim());
		profileRepository.save(profile);
		return profile();
	}

	@Transactional(readOnly = true)
	public PreferencesResponse preferences() {
		UserPreferences preferences = preferencesRepository.findByUserId(currentUser.requireUserId())
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PREFERENCES_NOT_FOUND", "Preferences not found."));
		return toPreferences(preferences);
	}

	@Transactional
	public PreferencesResponse updatePreferences(PreferencesRequest request) {
		if (!List.of("light", "dark").contains(request.theme())
				|| !List.of("English", "Spanish", "French").contains(request.language())) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PREFERENCES", "Theme or language is invalid.");
		}
		UserPreferences preferences = preferencesRepository.findByUserId(currentUser.requireUserId())
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PREFERENCES_NOT_FOUND", "Preferences not found."));
		preferences.setTheme(request.theme());
		preferences.setLanguage(request.language());
		preferences.setNotificationsEnabled(request.notificationsEnabled());
		preferences.setWeeklyCapacityHours(request.weeklyCapacityHours().setScale(2, RoundingMode.HALF_UP));
		preferences.setSavingsTarget(request.savingsTarget().setScale(2, RoundingMode.HALF_UP));
		if (request.currencyCode() != null) {
			String code = request.currencyCode().trim().toUpperCase(java.util.Locale.ROOT);
			if (code.isEmpty()) {
				preferences.setCurrencyCode(null);
			}
			else {
				try {
					java.util.Currency.getInstance(code);
				}
				catch (IllegalArgumentException e) {
					throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PREFERENCES", "\"" + request.currencyCode() + "\" is not an ISO 4217 currency code.");
				}
				preferences.setCurrencyCode(code);
			}
		}
		return toPreferences(preferencesRepository.save(preferences));
	}

	@Transactional
	public DeleteAccountResponse deleteCurrentAccount(DeleteAccountRequest request) {
		if (!"DELETE".equals(request.confirmation().trim())) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "CONFIRMATION_REQUIRED",
					"Type DELETE exactly to confirm permanent account deletion.");
		}
		UUID userId = currentUser.requireUserId();
		User locked = userRepository.findByIdForUpdate(userId)
				.orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Authentication is required."));
		if (locked.getPasswordHash() == null || !passwordEncoder.matches(request.currentPassword(), locked.getPasswordHash())) {
			throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_PASSWORD", "Current password is incorrect.");
		}
		ObjectNode metadata = auditLogService.getObjectMapper().createObjectNode();
		metadata.put("deletedAccountId", locked.getId().toString());
		auditLogService.createAnonymous("USER_ACCOUNT_DELETED", metadata);
		// PostgreSQL ON DELETE CASCADE removes profile, preferences, goals, milestones, dependencies,
		// schedule_events, income_entries, expense_entries, scenarios, security_questions, reset_tokens.
		// audit_logs.user_id is ON DELETE SET NULL so audit history is retained without personal data.
		String deletedEmail = locked.getEmail();
		userRepository.delete(locked);
		userRepository.flush();
		endAllSessionsAfterCommit(deletedEmail);
		log.info("account_deleted userId={}", userId);
		return new DeleteAccountResponse("Your account and all associated records have been permanently deleted.");
	}

	/**
	 * Expires every session of the deleted account, on every device, once the deletion has committed (never before:
	 * a rollback must leave the user signed in). The controller only invalidates the session that made the request.
	 * Without this, another session of the same email would keep working and, because users are resolved by email,
	 * would act as whoever registers that email next.
	 */
	private void endAllSessionsAfterCommit(String email) {
		if (TransactionSynchronizationManager.isActualTransactionActive()) {
			TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
				@Override
				public void afterCommit() {
					userSessionManager.invalidateAllSessionsForUser(email);
				}
			});
		}
		else {
			userSessionManager.invalidateAllSessionsForUser(email);
		}
	}

	private PreferencesResponse toPreferences(UserPreferences value) {
		return new PreferencesResponse(value.getUserId(), value.getTheme(), value.getLanguage(),
				value.isNotificationsEnabled(), value.getWeeklyCapacityHours(), value.getSavingsTarget(),
				value.getUpdatedAt(), value.getCurrencyCode());
	}
}
