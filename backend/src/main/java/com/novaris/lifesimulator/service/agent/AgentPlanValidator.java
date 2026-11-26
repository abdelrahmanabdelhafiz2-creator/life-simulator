package com.novaris.lifesimulator.service.agent;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Component;

import com.novaris.lifesimulator.dto.agent.AgentDtos;
import com.novaris.lifesimulator.dto.agent.AgentDtos.AgentPlan;
import com.novaris.lifesimulator.dto.agent.AgentDtos.MissingInfo;
import com.novaris.lifesimulator.dto.agent.AgentDtos.PlanStep;
import com.novaris.lifesimulator.service.agent.AgentTool.PlanRejectedException;
import com.novaris.lifesimulator.service.agent.AgentTool.ValidatedStep;
import com.novaris.lifesimulator.service.agent.AgentTool.ValidationContext;
import com.novaris.lifesimulator.service.agent.CapabilityContract.CapabilityId;
import com.novaris.lifesimulator.service.simulation.DomainConfiguration;

/**
 * The backend's decision about a plan. The model proposes; this class disposes. A plan runs only if every check passes:
 * supported schema version, a capability that exists and is available, only registered tools, arguments that each tool
 * accepts, a bounded number of steps, the report step last, and an entity that matches the conversation. The authenticated
 * user is not part of the plan at all: the entity and the account come from the request, never from the model.
 */
@Component
public class AgentPlanValidator {

	public record ValidatedPlan(AgentPlan plan, CapabilityId capability, List<ValidatedStep> steps, List<MissingInfo> missing,
			String clarification) {
	}

	private final ToolRegistry registry;
	private final CapabilityContractService contract;

	public AgentPlanValidator(ToolRegistry registry, CapabilityContractService contract) {
		this.registry = registry;
		this.contract = contract;
	}

	public ValidatedPlan validate(AgentPlan plan, DomainConfiguration domain, LocalDate today) {
		List<String> reasons = new ArrayList<>();
		if (!AgentDtos.SCHEMA_VERSION.equals(plan.schemaVersion())) {
			reasons.add("The plan schema version \"" + plan.schemaVersion() + "\" is not supported.");
		}
		CapabilityId capability = null;
		try {
			capability = CapabilityId.valueOf(plan.capability().trim().toUpperCase(Locale.ROOT));
			if (!contract.isAvailable(capability)) {
				reasons.add("The capability " + capability + " is not available.");
			}
			else if (contract.find(capability).map(c -> c.tools().isEmpty()).orElse(true)) {
				reasons.add("The capability " + capability + " has no tool that can run.");
			}
		}
		catch (IllegalArgumentException e) {
			reasons.add("\"" + plan.capability() + "\" is not a capability of Life Simulator.");
		}
		List<PlanStep> raw = plan.steps();
		if (raw.isEmpty()) {
			reasons.add("The plan has no steps.");
		}
		if (raw.size() > AgentOutputParser.MAX_STEPS) {
			reasons.add("The plan has more than " + AgentOutputParser.MAX_STEPS + " steps.");
		}
		ValidationContext context = new ValidationContext(domain, today);
		List<ValidatedStep> steps = new ArrayList<>();
		for (int i = 0; i < raw.size(); i++) {
			PlanStep step = raw.get(i);
			int number = i + 1;
			AgentTool tool = registry.find(step.tool()).orElse(null);
			if (tool == null) {
				reasons.add("Step " + number + " uses \"" + step.tool() + "\", which is not a registered tool.");
				continue;
			}
			if (!contract.isAvailable(tool.capability())) {
				reasons.add("Step " + number + " needs the capability " + tool.capability() + ", which is not available.");
				continue;
			}
			if ("build_report".equals(tool.name()) && number != raw.size()) {
				reasons.add("Step " + number + " (build_report) must be the last step.");
			}
			try {
				steps.add(tool.validate(step.args(), context));
			}
			catch (PlanRejectedException e) {
				e.reasons().forEach(r -> reasons.add("Step " + number + ": " + r));
			}
		}
		for (MissingInfo m : plan.missingInformation()) {
			if ("REQUIRED".equals(m.severity()) && m.question().isBlank()) {
				reasons.add("A required missing input (\"" + m.field() + "\") needs a question for the user.");
			}
		}
		if (!reasons.isEmpty()) {
			throw new PlanRejectedException(reasons);
		}
		String clarification = plan.clarification();
		if (clarification == null) {
			clarification = plan.missingInformation().stream().filter(m -> "REQUIRED".equals(m.severity())).map(MissingInfo::question)
					.findFirst().orElse(null);
		}
		return new ValidatedPlan(plan, capability, steps, plan.missingInformation(), clarification);
	}
}
