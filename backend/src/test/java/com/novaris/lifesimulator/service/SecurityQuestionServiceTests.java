package com.novaris.lifesimulator.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.novaris.lifesimulator.dto.security.SaveSecurityQuestionsRequest;
import com.novaris.lifesimulator.dto.security.SecurityQuestionAnswer;
import com.novaris.lifesimulator.entity.User;
import com.novaris.lifesimulator.entity.UserSecurityQuestion;
import com.novaris.lifesimulator.exception.ApiException;
import com.novaris.lifesimulator.repository.UserRepository;
import com.novaris.lifesimulator.repository.UserSecurityQuestionRepository;
import com.novaris.lifesimulator.security.CurrentUserService;

@ExtendWith(MockitoExtension.class)
class SecurityQuestionServiceTests {

	@Mock
	private UserSecurityQuestionRepository repository;
	@Mock
	private PasswordEncoder passwordEncoder;
	@Mock
	private CurrentUserService currentUser;
	@Mock
	private AuditLogService auditLogService;
	@Mock
	private UserRepository userRepository;
	@Mock
	private User user;

	private SecurityQuestionService service;

	@BeforeEach
	void setUp() {
		service = new SecurityQuestionService(repository, passwordEncoder, currentUser, auditLogService, userRepository);
	}

	@Test
	void validateQuestionsSucceedsWithThreeDistinctQuestionsAndAnswers() {
		var questions = List.of(
				new SecurityQuestionAnswer("first_school", "Oak Creek Elementary"),
				new SecurityQuestionAnswer("first_pet", "Barnaby"),
				new SecurityQuestionAnswer("childhood_city", "Seattle")
		);

		assertDoesNotThrow(() -> service.validateQuestions(questions));
	}

	@Test
	void validateQuestionsRejectsDuplicateQuestionIds() {
		var questions = List.of(
				new SecurityQuestionAnswer("first_school", "Oak Creek Elementary"),
				new SecurityQuestionAnswer("first_school", "Barnaby"),
				new SecurityQuestionAnswer("childhood_city", "Seattle")
		);

		ApiException ex = assertThrows(ApiException.class, () -> service.validateQuestions(questions));
		assertEquals("INVALID_REQUEST", ex.getCode());
		assertEquals("All security questions must be different.", ex.getMessage());
	}

	@Test
	void validateQuestionsRejectsDuplicateAnswersCaseInsensitiveAndTrimmed() {
		var questions = List.of(
				new SecurityQuestionAnswer("first_school", "Seattle"),
				new SecurityQuestionAnswer("first_pet", "  seattle  "),
				new SecurityQuestionAnswer("childhood_city", "Oak Creek")
		);

		ApiException ex = assertThrows(ApiException.class, () -> service.validateQuestions(questions));
		assertEquals("INVALID_REQUEST", ex.getCode());
		assertEquals("All security question answers must be different.", ex.getMessage());
	}

	@Test
	void validateQuestionsRejectsFewerThanThreeQuestions() {
		var questions = List.of(
				new SecurityQuestionAnswer("first_school", "Oak Creek"),
				new SecurityQuestionAnswer("first_pet", "Barnaby")
		);

		ApiException ex = assertThrows(ApiException.class, () -> service.validateQuestions(questions));
		assertEquals("INVALID_REQUEST", ex.getCode());
		assertEquals("Exactly 3 security questions are required.", ex.getMessage());
	}

	@Test
	void validateQuestionsRejectsShortAnswers() {
		var questions = List.of(
				new SecurityQuestionAnswer("first_school", "Oak Creek"),
				new SecurityQuestionAnswer("first_pet", "ab"),
				new SecurityQuestionAnswer("childhood_city", "Seattle")
		);

		ApiException ex = assertThrows(ApiException.class, () -> service.validateQuestions(questions));
		assertEquals("INVALID_REQUEST", ex.getCode());
		assertEquals("Security question answer must contain at least 3 characters.", ex.getMessage());
	}

	@Test
	void saveQuestionsReplacesQuestionsWhenCurrentPasswordMatches() {
		UUID userId = UUID.randomUUID();
		stubLockedUser(userId, "stored-hash");
		when(passwordEncoder.matches("right-password", "stored-hash")).thenReturn(true);
		when(passwordEncoder.encode(anyString())).thenReturn("answer-hash");
		UserSecurityQuestion existing = new UserSecurityQuestion();
		when(repository.findByUser_IdOrderByQuestionNumber(userId)).thenReturn(List.of(existing));

		var response = service.saveQuestions(saveRequest("right-password"));

		assertEquals("Security questions saved successfully.", response.message());
		verify(repository).deleteAll(List.of(existing));
		verify(repository, times(3)).save(any(UserSecurityQuestion.class));
		verify(passwordEncoder).encode("oak creek elementary");
		verify(auditLogService).createForUser("SECURITY_QUESTIONS_CHANGED", user);
	}

	@Test
	void saveQuestionsRejectsWrongPasswordAndLeavesQuestionsUntouched() {
		stubLockedUser(UUID.randomUUID(), "stored-hash");
		when(passwordEncoder.matches("wrong-password", "stored-hash")).thenReturn(false);

		ApiException ex = assertThrows(ApiException.class, () -> service.saveQuestions(saveRequest("wrong-password")));

		assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatus());
		assertEquals("INVALID_PASSWORD", ex.getCode());
		verifyNoInteractions(repository);
		verify(passwordEncoder, never()).encode(anyString());
		verifyNoInteractions(auditLogService);
	}

	@Test
	void saveQuestionsRejectsMissingOrBlankPasswordWithoutTouchingQuestions() {
		stubLockedUser(UUID.randomUUID(), "stored-hash");

		for (String badPassword : new String[] { null, "", "   " }) {
			ApiException ex = assertThrows(ApiException.class, () -> service.saveQuestions(saveRequest(badPassword)));
			assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatus());
			assertEquals("INVALID_PASSWORD", ex.getCode());
		}

		verifyNoInteractions(repository);
		verify(passwordEncoder, never()).matches(any(), any());
		verifyNoInteractions(auditLogService);
	}

	private void stubLockedUser(UUID userId, String passwordHash) {
		when(currentUser.requireUser()).thenReturn(user);
		when(user.getId()).thenReturn(userId);
		when(userRepository.findByIdForUpdate(userId)).thenReturn(Optional.of(user));
		// Not read when the supplied password is null/blank, so the stub must be lenient.
		lenient().when(user.getPasswordHash()).thenReturn(passwordHash);
	}

	private SaveSecurityQuestionsRequest saveRequest(String currentPassword) {
		return new SaveSecurityQuestionsRequest(currentPassword, List.of(
				new SaveSecurityQuestionsRequest.QuestionAnswer("first_school", "Oak Creek Elementary"),
				new SaveSecurityQuestionsRequest.QuestionAnswer("first_pet", "Barnaby"),
				new SaveSecurityQuestionsRequest.QuestionAnswer("childhood_city", "Seattle")));
	}
}
