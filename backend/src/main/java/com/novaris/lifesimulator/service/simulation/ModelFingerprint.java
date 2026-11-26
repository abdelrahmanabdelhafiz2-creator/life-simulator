package com.novaris.lifesimulator.service.simulation;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.novaris.lifesimulator.service.simulation.SimulationEngine.Scenario;

import tools.jackson.databind.json.JsonMapper;

/**
 * A fingerprint of everything an analysis calculated from: the model, what is known about it, the alternatives, the
 * projection settings. Two analyses with the same fingerprint ran on the same inputs; if the fingerprint of the current
 * inputs differs from the stored one, the stored result is outdated. Names and wording that do not reach the engine
 * (the title of the decision) are not part of it.
 */
public final class ModelFingerprint {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private ModelFingerprint() {
	}

	/**
	 * The alternatives as inputs. A change's {@code date} is left out on purpose: the only code that builds these scenarios
	 * (the decision model assembler) works it out as the day of the analysis plus the start month the person recorded, so it is
	 * not an input. With it in the hash, every stored analysis that has an alternative with a one-time cost would turn
	 * "outdated" the next day without anything having changed. The start month and the amounts, which are the inputs, stay in.
	 */
	private static List<Map<String, Object>> inputsOf(List<Scenario> scenarios) {
		List<Map<String, Object>> out = new ArrayList<>();
		if (scenarios == null) {
			return out;
		}
		for (Scenario scenario : scenarios) {
			List<Map<String, Object>> changes = new ArrayList<>();
			for (Change c : scenario.changes()) {
				Map<String, Object> change = new LinkedHashMap<>();
				change.put("type", c.type());
				change.put("target", c.target());
				change.put("name", c.name());
				change.put("value", c.value());
				change.put("value2", c.value2());
				change.put("priority", c.priority());
				change.put("month", c.effectiveMonth());
				changes.add(change);
			}
			Map<String, Object> entry = new LinkedHashMap<>();
			entry.put("name", scenario.name());
			entry.put("changes", changes);
			out.add(entry);
		}
		return out;
	}

	public static String of(KnownModel known, List<Scenario> scenarios, Integer horizonMonths, BigDecimal openingBalance) {
		return of(known, scenarios, horizonMonths, openingBalance, null);
	}

	/** As above, plus the amount of a savings goal. Without a savings target the fingerprint is exactly the earlier one. */
	public static String of(KnownModel known, List<Scenario> scenarios, Integer horizonMonths, BigDecimal openingBalance, BigDecimal savingsTarget) {
		SimulationModel m = known.model();
		Map<String, Object> parts = new LinkedHashMap<>();
		parts.put("engine", SimulationEngine.VERSION);
		parts.put("domain", m.domain().name());
		parts.put("capacity", m.capacity());
		parts.put("commitments", m.commitments());
		parts.put("objectives", m.objectives());
		parts.put("inflow", m.monthlyInflow());
		parts.put("outflow", m.monthlyOutflow());
		parts.put("reserve", m.reserveTarget());
		parts.put("risks", m.risks());
		parts.put("knowledge", known.knowledge());
		parts.put("scenarios", inputsOf(scenarios));
		parts.put("horizon", horizonMonths);
		parts.put("opening", openingBalance);
		if (savingsTarget != null) {
			parts.put("savingsTarget", savingsTarget);
		}
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(JSON.writeValueAsString(parts).getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
