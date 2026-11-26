package com.novaris.lifesimulator.security;

import java.util.List;
import java.util.Locale;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.session.SessionInformation;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Component;

/**
 * Manages active user sessions in the modular monolith.
 * Coordinates session invalidation across devices upon password change or reset.
 */
@Component
public class UserSessionManager {

	private static final Logger log = LoggerFactory.getLogger(UserSessionManager.class);

	private final SessionRegistry sessionRegistry;

	public UserSessionManager(SessionRegistry sessionRegistry) {
		this.sessionRegistry = sessionRegistry;
	}

	/**
	 * Invalidates all active authenticated sessions belonging to the given user email.
	 * Any subsequent request using an expired session cookie will be intercepted
	 * and rejected with HTTP 401 Unauthorized.
	 *
	 * @param email the user email whose sessions should be invalidated
	 */
	public void invalidateAllSessionsForUser(String email) {
		if (email == null || email.isBlank()) {
			return;
		}
		String normalized = email.trim().toLowerCase(Locale.ROOT);
		int count = 0;

		for (Object principal : sessionRegistry.getAllPrincipals()) {
			String principalUsername = null;
			if (principal instanceof UserDetails userDetails) {
				principalUsername = userDetails.getUsername();
			} else if (principal instanceof String principalStr) {
				principalUsername = principalStr;
			}

			if (principalUsername != null && principalUsername.trim().equalsIgnoreCase(normalized)) {
				List<SessionInformation> sessions = sessionRegistry.getAllSessions(principal, false);
				for (SessionInformation sessionInfo : sessions) {
					sessionInfo.expireNow();
					count++;
				}
			}
		}
		log.info("invalidated_user_sessions user={} session_count={}", normalized, count);
	}
}
