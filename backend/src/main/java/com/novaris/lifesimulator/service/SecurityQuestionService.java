package com.novaris.lifesimulator.service;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

import jakarta.transaction.Transactional;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import com.novaris.lifesimulator.dto.recovery.RecoveryStartResponse.SecurityQuestion;
import com.novaris.lifesimulator.dto.security.SaveSecurityQuestionsRequest;
import com.novaris.lifesimulator.dto.security.SaveSecurityQuestionsResponse;
import com.novaris.lifesimulator.dto.security.SecurityQuestionAnswer;
import com.novaris.lifesimulator.entity.User;
import com.novaris.lifesimulator.entity.UserSecurityQuestion;
import com.novaris.lifesimulator.exception.ApiException;
import com.novaris.lifesimulator.repository.UserRepository;
import com.novaris.lifesimulator.repository.UserSecurityQuestionRepository;
import com.novaris.lifesimulator.security.CurrentUserService;
import com.novaris.lifesimulator.security.SecurityQuestionCatalog;

@Service
public class SecurityQuestionService {

	private final UserSecurityQuestionRepository repository;
	private final PasswordEncoder passwordEncoder;
	private final CurrentUserService currentUser;
	private final AuditLogService auditLogService;
	private final UserRepository userRepository;

	public SecurityQuestionService(UserSecurityQuestionRepository repository,
			PasswordEncoder passwordEncoder, CurrentUserService currentUser,
			AuditLogService auditLogService, UserRepository userRepository) {
		this.repository = repository;
		this.passwordEncoder = passwordEncoder;
		this.currentUser = currentUser;
		this.auditLogService = auditLogService;
		this.userRepository = userRepository;
	}

	public void validateQuestions(List<SecurityQuestionAnswer> questions) {
		if (questions == null || questions.size() != 3) {
			throw new ApiException("INVALID_REQUEST", "Exactly 3 security questions are required.");
		}
		for (var q : questions) {
			if (q == null || q.questionId() == null || q.questionId().isBlank()) {
				throw new ApiException("INVALID_REQUEST", "Security question ID must not be blank.");
			}
			if (q.questionId().length() > 64) {
				throw new ApiException("INVALID_REQUEST", "Security question ID must be 64 characters or fewer.");
			}
			if (!SecurityQuestionCatalog.isValidQuestionId(q.questionId())) {
				throw new ApiException("INVALID_REQUEST", "Unknown or unapproved security question: " + q.questionId());
			}
			if (q.answer() == null || q.answer().isBlank()) {
				throw new ApiException("INVALID_REQUEST", "Security question answer must not be blank.");
			}
			String trimmed = q.answer().trim();
			if (trimmed.length() < 3) {
				throw new ApiException("INVALID_REQUEST", "Security question answer must contain at least 3 characters.");
			}
			if (q.answer().length() > 200) {
				throw new ApiException("INVALID_REQUEST", "Security question answer must be 200 characters or fewer.");
			}
		}
		var questionIds = questions.stream()
				.map(SecurityQuestionAnswer::questionId)
				.toList();
		if (questionIds.stream().distinct().count() != 3) {
			throw new ApiException("INVALID_REQUEST", "All security questions must be different.");
		}
		var normalizedAnswers = questions.stream()
				.map(q -> normalizeAnswer(q.answer()))
				.toList();
		if (normalizedAnswers.stream().distinct().count() != 3) {
			throw new ApiException("INVALID_REQUEST", "All security question answers must be different.");
		}
	}

	public void saveQuestionsForUser(User user, List<SecurityQuestionAnswer> questions) {
		validateQuestions(questions);
		for (int i = 0; i < 3; i++) {
			var qa = questions.get(i);
			var q = new UserSecurityQuestion();
			q.setUser(user);
			q.setQuestionNumber((short) (i + 1));
			q.setQuestionId(qa.questionId());
			q.setAnswerHash(passwordEncoder.encode(normalizeAnswer(qa.answer())));
			repository.save(q);
		}
	}

	@Transactional
	public SaveSecurityQuestionsResponse saveQuestions(SaveSecurityQuestionsRequest request) {
		var user = currentUser.requireUser();
		user = userRepository.findByIdForUpdate(user.getId())
				.orElseThrow(() -> new ApiException("UNAUTHORIZED", "Authentication is required."));
		UUID userId = user.getId();

		// Re-authenticate before touching anything: replacing the recovery answers must prove
		// knowledge of the current password, otherwise a hijacked session could take over the account.
		if (request.currentPassword() == null || request.currentPassword().isBlank()
				|| user.getPasswordHash() == null || user.getPasswordHash().isBlank()
				|| !passwordEncoder.matches(request.currentPassword(), user.getPasswordHash())) {
			throw new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_PASSWORD", "Current password is incorrect.");
		}

		List<SecurityQuestionAnswer> answers = request.questions() != null
				? request.questions().stream()
						.map(q -> new SecurityQuestionAnswer(q.questionId(), q.answer()))
						.toList()
				: null;

		validateQuestions(answers);

		// Delete existing questions for this user
		repository.deleteAll(repository.findByUser_IdOrderByQuestionNumber(userId));
		repository.flush();

		// Save new questions
		for (int i = 0; i < 3; i++) {
			var qa = answers.get(i);
			var q = new UserSecurityQuestion();
			q.setUser(user);
			q.setQuestionNumber((short) (i + 1));
			q.setQuestionId(qa.questionId());
			q.setAnswerHash(passwordEncoder.encode(normalizeAnswer(qa.answer())));
			repository.save(q);
		}

		auditLogService.createForUser("SECURITY_QUESTIONS_CHANGED", user);

		return new SaveSecurityQuestionsResponse("Security questions saved successfully.");
	}

	public List<SecurityQuestion> getQuestions() {
		return repository.findByUser_IdOrderByQuestionNumber(currentUser.requireUserId()).stream()
				.map(q -> new SecurityQuestion(q.getQuestionId(), questionText(q.getQuestionId())))
				.toList();
	}

	public String normalizeAnswer(String answer) {
		return answer.trim().toLowerCase(Locale.ROOT);
	}

	private String questionText(String questionId) {
		return SecurityQuestionCatalog.getQuestionText(questionId);
	}
}
