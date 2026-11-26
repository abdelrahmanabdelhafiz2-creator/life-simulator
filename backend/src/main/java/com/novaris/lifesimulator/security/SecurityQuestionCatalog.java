package com.novaris.lifesimulator.security;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

public final class SecurityQuestionCatalog {

	private static final Map<String, String> QUESTIONS;

	static {
		Map<String, String> m = new LinkedHashMap<>();
		m.put("first_school", "What was the name of your first school?");
		m.put("favorite_teacher", "What was the name of your favorite teacher?");
		m.put("childhood_city", "What city did you grow up in?");
		m.put("first_job", "What was the name of your first job?");
		m.put("favorite_book", "What is your favorite book?");
		m.put("mother_maiden_name", "What is your mother's maiden name?");
		m.put("first_pet", "What was the name of your first pet?");
		m.put("favorite_restaurant", "What is your favorite restaurant?");
		m.put("childhood_friend", "What is the name of your childhood best friend?");
		m.put("dream_job", "What did you want to be when you grew up?");
		QUESTIONS = Collections.unmodifiableMap(m);
	}

	private SecurityQuestionCatalog() {
	}

	public static boolean isValidQuestionId(String questionId) {
		return questionId != null && QUESTIONS.containsKey(questionId);
	}

	public static String getQuestionText(String questionId) {
		return QUESTIONS.getOrDefault(questionId, "Security question");
	}

	public static Set<String> getApprovedIds() {
		return QUESTIONS.keySet();
	}
}

