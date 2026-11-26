package com.novaris.lifesimulator.service.agent;

import java.util.List;

/**
 * The versioned Application Capability Contract: what Life Simulator actually supports, in a form the Agent receives
 * at run time and the UI can display. A capability is only ever shown as {@code IMPLEMENTED} when every tool it lists
 * is registered (see {@link CapabilityContractService}); the Agent is told it must not claim anything else.
 */
public record CapabilityContract(String contractVersion, String productName, List<CapabilityDescriptor> capabilities,
		List<ToolDescriptor> tools, List<String> entityTypes) {

	public enum CapabilityId {
		AI_REASONING_COPILOT,
		ADVANCED_DECISION_INTELLIGENCE,
		PERSONAL_DECISION_SIMULATION,
		INDEPENDENT_PRODUCT_ARCHITECTURE,
		LONG_TERM_TRAJECTORY_SIMULATION,
		RISK_UNCERTAINTY_ANALYSIS,
		GOAL_OPTIMIZATION_PRIORITIZATION,
		DECISION_HISTORY_LEARNING,
		DECISION_REPORTS_INSIGHTS
	}

	public enum ImplementationStatus {
		IMPLEMENTED,
		PARTIALLY_IMPLEMENTED,
		PLANNED,
		UNAVAILABLE
	}

	/**
	 * @param tools          names of the registered tools that deliver this capability (empty for an architectural constraint)
	 * @param dependsOn      capabilities whose output this one builds on
	 * @param limitations    what the capability deliberately does not do
	 */
	public record CapabilityDescriptor(
			CapabilityId id,
			String name,
			String description,
			String purpose,
			List<String> supportedEntityTypes,
			List<String> requiredData,
			List<String> optionalData,
			List<String> tools,
			String inputStructure,
			String outputStructure,
			List<String> validationRules,
			List<String> executionConstraints,
			ImplementationStatus status,
			List<CapabilityId> dependsOn,
			List<String> limitations) {
	}

	/** A registered tool. Tools are the only things a plan can execute. */
	public record ToolDescriptor(String name, CapabilityId capability, String description, String arguments, boolean mutating) {
	}
}
