package com.novaris.lifesimulator.service.simulation;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * One typed edit of a {@link SimulationModel}. The set of edits is closed on purpose: a plan cannot ask the engine
 * to do anything that is not listed here. Percent edits use plain percent (-10 means "10 percent lower").
 *
 * <p>{@code effectiveMonth} matters only for the long-term trajectory (the edit applies from that month on); a
 * scenario simulation applies every edit at once.
 */
public record Change(
		ChangeType type,
		String target,
		String name,
		BigDecimal value,
		BigDecimal value2,
		String priority,
		LocalDate date,
		int effectiveMonth) {

	public enum ChangeType {
		SET_CAPACITY,
		SET_MONTHLY_INFLOW,
		SET_MONTHLY_OUTFLOW,
		SET_RESERVE_TARGET,
		ADD_MONTHLY_INFLOW,
		ADD_MONTHLY_OUTFLOW,
		SCALE_CAPACITY_PERCENT,
		SCALE_INFLOW_PERCENT,
		SCALE_OUTFLOW_PERCENT,
		SCALE_OBJECTIVE_HOURS_PERCENT,
		SCALE_OBJECTIVE_COSTS_PERCENT,
		/** name + value (hours per week). */
		ADD_COMMITMENT,
		/** target (id or name). */
		REMOVE_COMMITMENT,
		/** name + value (hours per week) + value2 (one-time cost) + optional priority and date. */
		ADD_OBJECTIVE,
		REMOVE_OBJECTIVE,
		COMPLETE_OBJECTIVE,
		/** target + value (hours per week). */
		SET_OBJECTIVE_HOURS,
		/** target + value (one-time cost). */
		SET_OBJECTIVE_COST,
		/** target + value (whole months, 1..120). */
		POSTPONE_OBJECTIVE_MONTHS
	}

	public Change {
		if (type == null) {
			throw new IllegalArgumentException("A change needs a type.");
		}
		if (effectiveMonth < 0) {
			throw new IllegalArgumentException("effectiveMonth cannot be negative.");
		}
	}

	public static Change of(ChangeType type, BigDecimal value) {
		return new Change(type, null, null, value, null, null, null, 0);
	}

	public static Change targeted(ChangeType type, String target, BigDecimal value) {
		return new Change(type, target, null, value, null, null, null, 0);
	}

	public Change atMonth(int month) {
		return new Change(type, target, name, value, value2, priority, date, month);
	}

	/** Short human description used in warnings and reports. */
	public String describe() {
		StringBuilder sb = new StringBuilder(type.name());
		if (target != null) {
			sb.append(" '").append(target).append('\'');
		}
		if (name != null) {
			sb.append(" '").append(name).append('\'');
		}
		if (value != null) {
			sb.append(' ').append(value.stripTrailingZeros().toPlainString());
		}
		return sb.toString();
	}
}
