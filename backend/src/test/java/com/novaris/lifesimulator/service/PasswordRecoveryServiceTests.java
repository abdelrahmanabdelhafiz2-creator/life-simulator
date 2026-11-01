package com.novaris.lifesimulator.service;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import com.novaris.lifesimulator.dto.recovery.ResetPasswordRequest;
import com.novaris.lifesimulator.entity.PasswordResetToken;
import com.novaris.lifesimulator.entity.User;
import com.novaris.lifesimulator.exception.ApiException;
import com.novaris.lifesimulator.repository.PasswordResetTokenRepository;
import com.novaris.lifesimulator.repository.UserRepository;
import com.novaris.lifesimulator.repository.UserSecurityQuestionRepository;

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
	private PasswordResetToken token;
	@Mock
	private User user;

	private PasswordRecoveryService service;

	@BeforeEach
	void setUp() {
		service = new PasswordRecoveryService(userRepository, securityQuestionRepository, tokenRepository,
				new BCryptPasswordEncoder(), auditLogService);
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
		when(user.getId()).thenReturn(java.util.UUID.randomUUID());

		service.resetPassword(new ResetPasswordRequest(rawToken, "new-password-long-enough"));

		verify(tokenRepository).saveAndFlush(token);
		verify(tokenRepository).deleteByUser_IdAndUsedAtIsNull(user.getId());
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

		ApiException exception = org.junit.jupiter.api.Assertions.assertThrows(ApiException.class,
				() -> service.resetPassword(new ResetPasswordRequest("secure-reset-token", "new-password-long-enough")));
		org.junit.jupiter.api.Assertions.assertEquals("EXPIRED_TOKEN", exception.getCode());

		verify(userRepository, never()).save(any());
		verify(tokenRepository, never()).saveAndFlush(any());
	}
}
