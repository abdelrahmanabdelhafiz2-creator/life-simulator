package com.novaris.lifesimulator.service.simulation;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import com.novaris.lifesimulator.service.simulation.SimulationModel.Commitment;
import com.novaris.lifesimulator.service.simulation.SimulationModel.Objective;
import com.novaris.lifesimulator.service.simulation.SimulationModel.RiskFactor;

/** Builders for pure engine tests. */
final class Models {

	static final LocalDate TODAY = LocalDate.of(2026, 11, 14);

	private Models() {
	}

	static BigDecimal d(String value) {
		return new BigDecimal(value);
	}

	static Objective objective(String id, String priority, String status, String date, String hours, String cost) {
		return new Objective(id, "Objective " + id, priority, status, date == null ? null : LocalDate.parse(date), d(hours), d(cost),
				BigDecimal.ZERO, List.of());
	}

	static Objective objective(String id, String priority, String status, String date, String hours, String cost, String progress,
			String... dependsOn) {
		return new Objective(id, "Objective " + id, priority, status, date == null ? null : LocalDate.parse(date), d(hours), d(cost),
				d(progress), List.of(dependsOn));
	}

	static SimulationModel model(DomainConfiguration domain, String capacity, String committedHours, String inflow, String outflow,
			String reserve, Objective... objectives) {
		List<Commitment> commitments = new ArrayList<>();
		if (committedHours != null) {
			commitments.add(Commitment.ofWeeklyHours("c1", "Commitments", d(committedHours)));
		}
		return new SimulationModel(domain, "Test " + domain.name(), d(capacity), commitments, List.of(objectives), d(inflow),
				d(outflow), d(reserve), List.of());
	}

	static SimulationModel individual(String capacity, String committedHours, String inflow, String outflow, String reserve,
			Objective... objectives) {
		return model(DomainConfiguration.INDIVIDUAL, capacity, committedHours, inflow, outflow, reserve, objectives);
	}

	static SimulationModel withRisks(SimulationModel m, RiskFactor... risks) {
		return new SimulationModel(m.domain(), m.name(), m.capacity(), m.commitments(), m.objectives(), m.monthlyInflow(),
				m.monthlyOutflow(), m.reserveTarget(), List.of(risks));
	}

	static List<String> types(List<com.novaris.lifesimulator.dto.conflict.ConflictResponse> conflicts) {
		return conflicts.stream().map(com.novaris.lifesimulator.dto.conflict.ConflictResponse::type).toList();
	}
}
