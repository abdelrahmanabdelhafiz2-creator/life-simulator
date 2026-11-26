package com.novaris.lifesimulator.service.agent;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.novaris.lifesimulator.service.agent.CapabilityContract.CapabilityId;
import com.novaris.lifesimulator.service.simulation.DomainConfiguration;
import com.novaris.lifesimulator.service.simulation.InputKnowledge;
import com.novaris.lifesimulator.service.simulation.KnownModel;
import com.novaris.lifesimulator.service.simulation.SimulationModel;

import tools.jackson.databind.JsonNode;

/**
 * A registered, allow-listed action the Agent may put in a plan. A plan can name tools only by {@link #name()}; it
 * cannot name a Java method, a query or a command. Each tool validates its own arguments (type, bounds, unknown keys)
 * before anything runs, and executes only deterministic, read-only work over the in-memory model.
 */
public interface AgentTool {

	String name();

	CapabilityId capability();

	/** One sentence for the prompt and the contract. */
	String description();

	/** The arguments the tool accepts, for the prompt and the contract. */
	String arguments();

	/** Whether the tool changes stored data. Plan tools never do; data changes travel as confirmed operations. */
	default boolean mutating() {
		return false;
	}

	/** Parses and checks the arguments. Throws {@link PlanRejectedException} listing every problem found. */
	ValidatedStep validate(JsonNode args, ValidationContext context);

	StepOutcome execute(ValidatedStep step, ExecutionContext context);

	record ValidationContext(DomainConfiguration domain, LocalDate today) {
	}

	record ValidatedStep(String tool, Object args) {
	}

	/**
	 * @param model      the assembled, immutable model of the entity being analysed (read once, before execution)
	 * @param priorData  results of the steps that ran before this one, by tool name (used by the report builder)
	 * @param knowledge  which inputs of the model were actually supplied (an input nobody supplied is not zero)
	 */
	record ExecutionContext(SimulationModel model, UUID entityId, UUID userId, LocalDate today, String objective,
			Map<String, JsonNode> priorData, InputKnowledge knowledge) {

		/** A context for a model whose data is complete by construction. */
		public ExecutionContext(SimulationModel model, UUID entityId, UUID userId, LocalDate today, String objective,
				Map<String, JsonNode> priorData) {
			this(model, entityId, userId, today, objective, priorData, InputKnowledge.FULL);
		}

		public KnownModel known() {
			return new KnownModel(model, knowledge);
		}
	}

	record StepOutcome(String tool, CapabilityId capability, Status status, String message, JsonNode data) {
		public enum Status { COMPLETED, FAILED, SKIPPED }

		public static StepOutcome completed(String tool, CapabilityId capability, JsonNode data) {
			return new StepOutcome(tool, capability, Status.COMPLETED, "", data);
		}

		public static StepOutcome failed(String tool, CapabilityId capability, String message) {
			return new StepOutcome(tool, capability, Status.FAILED, message, null);
		}

		public static StepOutcome skipped(String tool, CapabilityId capability, String message) {
			return new StepOutcome(tool, capability, Status.SKIPPED, message, null);
		}
	}

	/** The plan was refused. Each reason is a complete sentence that is safe to show. */
	class PlanRejectedException extends RuntimeException {
		private final List<String> reasons;

		public PlanRejectedException(List<String> reasons) {
			super(String.join(" ", reasons));
			this.reasons = List.copyOf(reasons);
		}

		public PlanRejectedException(String reason) {
			this(List.of(reason));
		}

		public List<String> reasons() {
			return reasons;
		}
	}
}
