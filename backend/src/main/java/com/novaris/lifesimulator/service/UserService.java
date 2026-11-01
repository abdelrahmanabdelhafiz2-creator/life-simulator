package com.novaris.lifesimulator.service;

import java.util.List;

import jakarta.transaction.Transactional;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.novaris.lifesimulator.dto.user.PreferencesRequest;
import com.novaris.lifesimulator.dto.user.PreferencesResponse;
import com.novaris.lifesimulator.dto.user.ProfileResponse;
import com.novaris.lifesimulator.dto.user.ProfileUpdateRequest;
import com.novaris.lifesimulator.entity.UserPreferences;
import com.novaris.lifesimulator.entity.UserProfile;
import com.novaris.lifesimulator.exception.ApiException;
import com.novaris.lifesimulator.repository.UserPreferencesRepository;
import com.novaris.lifesimulator.repository.UserProfileRepository;
import com.novaris.lifesimulator.security.CurrentUserService;

@Service
public class UserService {

	private final CurrentUserService currentUser;
	private final UserProfileRepository profileRepository;
	private final UserPreferencesRepository preferencesRepository;

	public UserService(CurrentUserService currentUser, UserProfileRepository profileRepository,
			UserPreferencesRepository preferencesRepository) {
		this.currentUser = currentUser;
		this.profileRepository = profileRepository;
		this.preferencesRepository = preferencesRepository;
	}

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
		profile.setPlanningFocus(request.planningFocus());
		return profile();
	}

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
		preferences.setWeeklyCapacityHours(request.weeklyCapacityHours());
		preferences.setSavingsTarget(request.savingsTarget());
		return toPreferences(preferences);
	}

	private PreferencesResponse toPreferences(UserPreferences value) {
		return new PreferencesResponse(value.getUserId(), value.getTheme(), value.getLanguage(),
				value.isNotificationsEnabled(), value.getWeeklyCapacityHours(), value.getSavingsTarget(),
				value.getUpdatedAt());
	}
}
