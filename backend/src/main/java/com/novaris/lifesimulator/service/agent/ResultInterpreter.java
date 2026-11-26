package com.novaris.lifesimulator.service.agent;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.novaris.lifesimulator.dto.agent.AgentDtos.AnalysisNarrative;
import com.novaris.lifesimulator.dto.agent.AgentDtos.MissingInfo;
import com.novaris.lifesimulator.dto.agent.AgentDtos.NarrativeView;
import com.novaris.lifesimulator.dto.agent.AgentDtos.ProviderUsage;
import com.novaris.lifesimulator.service.agent.AgentJson.AgentOutputException;
import com.novaris.lifesimulator.service.agent.AgentTool.StepOutcome;
import com.novaris.lifesimulator.service.ai.AiGateway;
import com.novaris.lifesimulator.service.ai.LlmClient.LlmMessage;
import com.novaris.lifesimulator.service.ai.LlmClient.LlmRequest;
import com.novaris.lifesimulator.service.ai.LlmException;
import com.novaris.lifesimulator.service.simulation.DomainConfiguration;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Explains verified results. The model receives only the verified step results and writes an explanation; the explanation
 * is then parsed strictly and every number in it is checked against the results ({@link NarrativeGrounding}). An
 * explanation that fails either check, or no explanation at all, is replaced by the deterministic one, and the response
 * says which one the user is reading and why.
 */
@Service
public class ResultInterpreter {

	private static final Logger log = LoggerFactory.getLogger(ResultInterpreter.class);
	private static final int MAX_PROMPT_CHARS = 24_000;

	public record Interpretation(NarrativeView narrative, ProviderUsage usage) {
	}

	private final AiGateway gateway;
	private final MasterPromptManager prompts;
	private final AgentOutputParser parser;

	public ResultInterpreter(AiGateway gateway, MasterPromptManager prompts, AgentOutputParser parser) {
		this.gateway = gateway;
		this.prompts = prompts;
		this.parser = parser;
	}

	public Interpretation interpret(UUID userId, boolean useAi, String objective, DomainConfiguration subject, List<StepOutcome> steps,
			List<String> assumptions, List<MissingInfo> missing, List<String> warnings) {
		AnalysisNarrative deterministic = DeterministicNarrator.narrate(steps, missing, assumptions, warnings);
		if (!useAi) {
			return new Interpretation(new NarrativeView("DETERMINISTIC", deterministic, "The explanation was written by Life Simulator's fixed templates; no AI was used."),
					ProviderUsage.none("AI was not used for the explanation."));
		}
		ObjectNode verified = AgentJson.MAPPER.createObjectNode();
		ArrayNode stepNodes = verified.putArray("steps");
		for (StepOutcome s : steps) {
			ObjectNode n = stepNodes.addObject();
			n.put("tool", s.tool());
			n.put("status", s.status().name());
			n.put("message", s.message());
			if (s.data() != null) {
				n.set("data", s.data());
			}
		}
		try {
			ObjectNode context = AgentJson.MAPPER.createObjectNode();
			context.put("objective", objective);
			context.set("verifiedResults", compact(verified));
			context.set("assumptions", AgentJson.tree(assumptions));
			String system = prompts.systemPrompt(MasterPromptManager.Task.ANALYSIS_EXPLAIN, subject, AgentJson.write(context));
			List<LlmMessage> messages = List.of(LlmMessage.user("Explain the verified results for this objective: " + objective));
			AiGateway.Result first = gateway.generate(userId, new LlmRequest(system, messages, true, new BigDecimal("0.2"), null));
			ProviderUsage usage = usage(first);
			AnalysisNarrative narrative;
			try {
				narrative = parser.parseNarrative(first.response().text()).narrative();
			}
			catch (AgentOutputException bad) {
				List<LlmMessage> retry = new ArrayList<>(messages);
				retry.add(LlmMessage.assistant(truncate(first.response().text(), 1500)));
				retry.add(LlmMessage.user("That answer was not usable: " + bad.getMessage() + " Answer again with only the JSON object described in the task."));
				AiGateway.Result second = gateway.generate(userId, new LlmRequest(system, retry, true, new BigDecimal("0.2"), null));
				usage = usage(second);
				try {
					narrative = parser.parseNarrative(second.response().text()).narrative();
				}
				catch (AgentOutputException again) {
					return fallback(deterministic, usage, "The AI explanation was not in a usable form (" + again.getMessage() + "), so the standard explanation is shown.");
				}
			}
			List<String> ungrounded = NarrativeGrounding.ungrounded(narrative, verified);
			if (!ungrounded.isEmpty()) {
				log.info("agent_narrative_rejected ungroundedCount={}", ungrounded.size());
				return fallback(deterministic, usage, "The AI explanation was discarded because it contained numbers that are not in the verified results ("
						+ String.join(", ", ungrounded) + "). The standard explanation is shown instead.");
			}
			return new Interpretation(new NarrativeView("AI", narrative, "Written by the AI from the verified results; every number in it was checked against them."), usage);
		}
		catch (LlmException e) {
			return new Interpretation(new NarrativeView("DETERMINISTIC", deterministic,
					"The AI explanation is unavailable (" + e.getMessage() + "). The standard explanation is shown."),
					ProviderUsage.none("The AI provider could not be used: " + e.getMessage()));
		}
	}

	private static Interpretation fallback(AnalysisNarrative deterministic, ProviderUsage usage, String note) {
		return new Interpretation(new NarrativeView("DETERMINISTIC", deterministic, note), usage);
	}

	static ProviderUsage usage(AiGateway.Result r) {
		return new ProviderUsage(true, r.used().source().name(), r.used().type().name(), r.response().model(), r.fallbackUsed(), r.fallbackReason(),
				"Answered by " + r.providerLabel() + ".");
	}

	/** Shrinks long series for the prompt (the full results are still what the numbers are checked against). */
	static JsonNode compact(ObjectNode verified) {
		ObjectNode copy = verified.deepCopy();
		for (JsonNode step : copy.path("steps")) {
			JsonNode data = step.path("data");
			if (data instanceof ObjectNode obj && obj.path("periods") instanceof ArrayNode periods && periods.size() > 13) {
				ArrayNode kept = AgentJson.MAPPER.createArrayNode();
				for (int i = 0; i < periods.size(); i++) {
					if (i % 6 == 0 || i == periods.size() - 1) {
						kept.add(periods.get(i));
					}
				}
				obj.set("periods", kept);
			}
		}
		if (AgentJson.write(copy).length() > MAX_PROMPT_CHARS) {
			for (JsonNode step : copy.path("steps")) {
				if (step.path("data") instanceof ObjectNode obj) {
					obj.remove("periods");
					obj.remove("sensitivity");
				}
			}
		}
		return copy;
	}

	private static String truncate(String s, int max) {
		return s == null || s.length() <= max ? s : s.substring(0, max);
	}
}
