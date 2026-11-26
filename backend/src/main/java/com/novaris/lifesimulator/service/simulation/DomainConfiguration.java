package com.novaris.lifesimulator.service.simulation;

import java.math.BigDecimal;
import java.util.Locale;

/**
 * The only thing that differs between an individual, a company and a digital platform: names, wording and the bounds
 * that are meaningful for each. The calculations are shared; there is exactly one engine ({@link SimulationEngine}).
 * Adding a new kind of entity means adding a constant here and, if its data lives in {@code entity_items}, nothing
 * else in the engine.
 *
 * <p>The engine's neutral concepts are: weekly effort <i>capacity</i>, weekly <i>commitments</i> that consume it,
 * <i>objectives</i> that need weekly effort and a one-time cost, a monthly <i>inflow</i> and <i>outflow</i> of money, a
 * monthly <i>reserve</i> target, and <i>risk factors</i>.
 */
public enum DomainConfiguration {

	INDIVIDUAL("individual", "goals", "commitments", "income", "expenses", "savings target",
			new BigDecimal("168.00")),
	COMPANY("company", "objectives", "operational commitments", "revenue", "operating costs", "cash reserve target",
			new BigDecimal("10000000.00")),
	PLATFORM("digital platform", "initiatives", "operational load", "revenue", "running costs", "reserve target",
			new BigDecimal("10000000.00"));

	private final String entityLabel;
	private final String objectives;
	private final String commitments;
	private final String inflow;
	private final String outflow;
	private final String reserve;
	private final BigDecimal maxCapacity;

	DomainConfiguration(String entityLabel, String objectives, String commitments, String inflow, String outflow,
			String reserve, BigDecimal maxCapacity) {
		this.entityLabel = entityLabel;
		this.objectives = objectives;
		this.commitments = commitments;
		this.inflow = inflow;
		this.outflow = outflow;
		this.reserve = reserve;
		this.maxCapacity = maxCapacity;
	}

	public String entityLabel() { return entityLabel; }
	/** Plural noun for the things being pursued: goals, objectives, initiatives. */
	public String objectives() { return objectives; }
	public String commitments() { return commitments; }
	public String inflow() { return inflow; }
	public String outflow() { return outflow; }
	public String reserve() { return reserve; }
	/** Largest weekly effort capacity that makes sense (an individual has 168 hours in a week). */
	public BigDecimal maxCapacity() { return maxCapacity; }

	public static DomainConfiguration parse(String value) {
		if (value == null || value.isBlank()) {
			throw new IllegalArgumentException("Entity type is required.");
		}
		return DomainConfiguration.valueOf(value.trim().toUpperCase(Locale.ROOT));
	}
}
