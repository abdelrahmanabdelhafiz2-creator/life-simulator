package com.novaris.lifesimulator.service;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

import jakarta.transaction.Transactional;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import com.novaris.lifesimulator.dto.security.SaveSecurityQuestionsRequest;
import com.novaris.lifesimulator.dto.security.SaveSecurityQuestionsResponse;
import com.novaris.lifesimulator.dto.recovery.RecoveryStartResponse.SecurityQuestion;
import com.novaris.lifesimulator.entity.UserSecurityQuestion;
import com.novaris.lifesimulator.exception.ApiException;
import com.novaris.lifesimulator.repository.UserSecurityQuestionRepository;
import com.novaris.lifesimulator.repository.UserRepository;
import com.novaris.lifesimulator.security.CurrentUserService;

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

	@Transactional
	public SaveSecurityQuestionsResponse saveQuestions(SaveSecurityQuestionsRequest request) {
		var user = currentUser.requireUser();
		user = userRepository.findByIdForUpdate(user.getId())
				.orElseThrow(() -> new ApiException("UNAUTHORIZED", "Authentication is required."));
		UUID userId = user.getId();
		
		// Validate exactly 3 questions
		if (request.questions().size() != 3) {
			throw new ApiException("INVALID_REQUEST", "Exactly 3 security questions are required.");
		}
		
		// Validate all question IDs are different
		var questionIds = request.questions().stream()
				.map(question -> question.questionId())
				.toList();
		if (questionIds.stream().distinct().count() != 3) {
			throw new ApiException("INVALID_REQUEST", "All security questions must be different.");
		}
		
		// Delete existing questions for this user
		repository.deleteAll(repository.findByUser_IdOrderByQuestionNumber(userId));
		repository.flush();
		
		// Save new questions
		for (int i = 0; i < 3; i++) {
			var qa = request.questions().get(i);
			var q = new UserSecurityQuestion();
			q.setUser(currentUser.requireUser());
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

	private String normalizeAnswer(String answer) {
		return answer.trim().toLowerCase(Locale.ROOT);
	}

	private String questionText(String questionId) {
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