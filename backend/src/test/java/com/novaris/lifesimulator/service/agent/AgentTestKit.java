package com.novaris.lifesimulator.service.agent;

import java.time.LocalDate;
import java.util.List;

import com.novaris.lifesimulator.service.agent.HistoryAndReportTools.BuildReportTool;
import com.novaris.lifesimulator.service.agent.HistoryAndReportTools.GetDecisionHistoryTool;
import com.novaris.lifesimulator.service.agent.SimulationTools.AnalyzeRiskTool;
import com.novaris.lifesimulator.service.agent.SimulationTools.CompareAlternativesTool;
import com.novaris.lifesimulator.service.agent.SimulationTools.GetEntitySummaryTool;
import com.novaris.lifesimulator.service.agent.SimulationTools.PrioritizeGoalsTool;
import com.novaris.lifesimulator.service.agent.SimulationTools.ProjectTrajectoryTool;
import com.novaris.lifesimulator.service.agent.SimulationTools.RunSimulationTool;
import com.novaris.lifesimulator.service.simulation.DomainConfiguration;
import com.novaris.lifesimulator.service.simulation.SimulationModel;
import com.novaris.lifesimulator.service.simulation.SimulationModel.Commitment;
import com.novaris.lifesimulator.service.simulation.SimulationModel.Objective;

import java.math.BigDecimal;

/** Real registry, contract and prompt manager for pure tests (no Spring, no database). */
final class AgentTestKit {

	static final LocalDate TODAY = LocalDate.of(2026, 11, 14);

	final ToolRegistry registry = new ToolRegistry(List.of(new GetEntitySummaryTool(), new RunSimulationTool(), new CompareAlternativesTool(),
			new ProjectTrajectoryTool(), new AnalyzeRiskTool(), new PrioritizeGoalsTool(), new GetDecisionHistoryTool(null), new BuildReportTool(),
			new SimulationTools.EvaluateSavingsGoalTool()));
	final CapabilityContractService contract = new CapabilityContractService(registry);
	final MasterPromptManager prompts = new MasterPromptManager(contract);
	final AgentOutputParser parser = new AgentOutputParser();
	final AgentPlanValidator validator = new AgentPlanValidator(registry, contract);
	final AgentExecutionCoordinator executor = new AgentExecutionCoordinator(registry);

	static BigDecimal d(String v) {
		return new BigDecimal(v);
	}

	/** capacity 40, committed 25 (15 free); goals need 10 + 8; money 3000 - 1800. */
	static SimulationModel sampleModel() {
		return new SimulationModel(DomainConfiguration.INDIVIDUAL, "Your plan", d("40"),
				List.of(Commitment.ofWeeklyHours("c1", "University", d("25"))),
				List.of(new Objective("A", "Thesis", "HIGH", "PLANNING", LocalDate.of(2027, 6, 30), d("10"), d("600"), d("0"), List.of()),
						new Objective("B", "Startup", "HIGH", "IN_PROGRESS", LocalDate.of(2027, 3, 1), d("8"), d("400"), d("20"), List.of("A"))),
				d("3000"), d("1800"), d("500"), List.of());
	}
}
