package com.novaris.lifesimulator.service.ai;

/** The wire format a provider speaks. One {@link LlmClient} adapter exists per protocol. */
public enum Protocol {
	GEMINI_GENERATE_CONTENT,
	OPENAI_CHAT_COMPLETIONS
}
