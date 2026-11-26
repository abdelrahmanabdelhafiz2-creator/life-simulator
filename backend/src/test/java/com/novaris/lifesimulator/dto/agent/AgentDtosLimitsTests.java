package com.novaris.lifesimulator.dto.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;

import org.junit.jupiter.api.Test;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;

import com.novaris.lifesimulator.dto.agent.AgentDtos.AnalyzeRequest;
import com.novaris.lifesimulator.dto.agent.AgentDtos.MessageRequest;

/** The chat and "Analyze now" once disagreed (4000 against 2000). They now share one constant, and this keeps it that way. */
class AgentDtosLimitsTests {

	private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();

	@Test
	void a_chat_message_and_an_analysis_objective_accept_exactly_the_same_length() throws Exception {
		int message = MessageRequest.class.getDeclaredField("message").getAnnotation(jakarta.validation.constraints.Size.class).max();
		int objective = AnalyzeRequest.class.getDeclaredField("objective").getAnnotation(jakarta.validation.constraints.Size.class).max();
		assertEquals(AgentDtos.MAX_TEXT_LENGTH, message);
		assertEquals(AgentDtos.MAX_TEXT_LENGTH, objective);
	}

	@Test
	void the_same_text_is_valid_as_a_message_and_as_an_objective_up_to_the_limit_and_refused_beyond_it() {
		String atLimit = "a".repeat(AgentDtos.MAX_TEXT_LENGTH);
		String beyond = "a".repeat(AgentDtos.MAX_TEXT_LENGTH + 1);

		assertTrue(VALIDATOR.validate(new MessageRequest(atLimit)).isEmpty());
		assertTrue(VALIDATOR.validate(analyze(atLimit)).isEmpty());

		Set<ConstraintViolation<MessageRequest>> chat = VALIDATOR.validate(new MessageRequest(beyond));
		Set<ConstraintViolation<AnalyzeRequest>> analysis = VALIDATOR.validate(analyze(beyond));
		assertEquals(1, chat.size());
		assertEquals(1, analysis.size());
		assertNotNull(chat.iterator().next().getMessage());
	}

	private static AnalyzeRequest analyze(String objective) {
		return new AnalyzeRequest(null, null, objective, null, null, null, null);
	}
}
