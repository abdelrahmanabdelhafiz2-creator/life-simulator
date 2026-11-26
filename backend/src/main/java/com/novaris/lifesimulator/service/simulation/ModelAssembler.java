package com.novaris.lifesimulator.service.simulation;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.novaris.lifesimulator.entity.EntityItem;
import com.novaris.lifesimulator.entity.GoalDependency;
import com.novaris.lifesimulator.entity.LifeGoal;
import com.novaris.lifesimulator.entity.PlanningEntity;
import com.novaris.lifesimulator.entity.ScheduleEvent;
import com.novaris.lifesimulator.exception.ApiException;
import com.novaris.lifesimulator.repository.EntityItemRepository;
import com.novaris.lifesimulator.repository.ExpenseEntryRepository;
import com.novaris.lifesimulator.repository.IncomeEntryRepository;
import com.novaris.lifesimulator.repository.PlanningEntityRepository;
import com.novaris.lifesimulator.security.CurrentUserService;
import com.novaris.lifesimulator.service.ConflictDetectionService;
import com.novaris.lifesimulator.service.PlanningCalculator;
import com.novaris.lifesimulator.service.PlanningCalculator.Snapshot;
import com.novaris.lifesimulator.service.simulation.SimulationModel.Commitment;
import com.novaris.lifesimulator.service.simulation.SimulationModel.Objective;
import com.novaris.lifesimulator.service.simulation.SimulationModel.RiskFactor;

/**
 * Turns stored data into the engine's neutral {@link SimulationModel}.
 *
 * <ul>
 * <li>{@code entityId == null}: the user's own plan. Goals, schedule, budget and preferences are read through the same
 * {@link ConflictDetectionService#loadSnapshot()} the conflict center uses, so both always see one consistent
 * snapshot of the same data.</li>
 * <li>otherwise: the items of a company or platform that the signed-in user owns (a foreign id is a 404).</li>
 * </ul>
 * The result is immutable; analysis then runs on it without touching the database.
 */
@Service
public class ModelAssembler {

	private final ConflictDetectionService conflictService;
	private final PlanningEntityRepository entities;
	private final EntityItemRepository items;
	private final CurrentUserService currentUser;
	private final IncomeEntryRepository incomes;
	private final ExpenseEntryRepository expenses;

	public ModelAssembler(ConflictDetectionService conflictService, PlanningEntityRepository entities,
			EntityItemRepository items, CurrentUserService currentUser, IncomeEntryRepository incomes, ExpenseEntryRepository expenses) {
		this.conflictService = conflictService;
		this.entities = entities;
		this.items = items;
		this.currentUser = currentUser;
		this.incomes = incomes;
		this.expenses = expenses;
	}

	/**
	 * Like {@link #assemble} and also says what is known. For the user's own plan, income counts as known when at least one
	 * income entry is saved and expenses when at least one expense entry is saved: a saved plan with expenses only has no
	 * known income, which is not the same as an income of zero. For a company or platform, each building block (capacity,
	 * inflow, outflow, reserve) is known when at least one item of that kind exists.
	 */
	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public KnownModel assembleKnown(UUID entityId) {
		UUID userId = currentUser.requireUserId();
		if (entityId == null) {
			Snapshot snapshot = conflictService.loadSnapshot();
			return new KnownModel(fromSnapshot(snapshot, "Your plan"),
					knowledgeOfSnapshot(snapshot, !incomes.findByOwner_Id(userId).isEmpty(), !expenses.findByOwner_Id(userId).isEmpty()));
		}
		PlanningEntity entity = entities.findByIdAndOwnerUserId(entityId, userId)
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ENTITY_NOT_FOUND", "Entity not found."));
		return fromItemsKnown(entity, items.findByEntityIdAndOwnerUserIdOrderByKindAscNameAsc(entityId, userId));
	}

	public static InputKnowledge knowledgeOfSnapshot(Snapshot snapshot, boolean hasIncomeEntries, boolean hasExpenseEntries) {
		boolean activeGoals = snapshot.goals().stream().anyMatch(g -> PlanningCalculator.isActiveStatus(g.getStatus()));
		InputKnowledge k = new InputKnowledge(true, hasIncomeEntries, hasExpenseEntries, snapshot.savingsTarget() != null && snapshot.savingsTarget().signum() > 0,
				activeGoals, java.util.Set.of(), java.util.Set.of(), java.util.List.of());
		if (snapshot.weeklyCapacityHours() != null && snapshot.weeklyCapacityHours().compareTo(new BigDecimal("40.00")) == 0) {
			k = k.withAssumption("The weekly capacity of 40 hours comes from your preferences; 40 is the platform default until you change it.");
		}
		if (snapshot.goals().stream().anyMatch(g -> PlanningCalculator.isActiveStatus(g.getStatus()) && PlanningCalculator.scale2(g.getRequiredWeeklyHours()).signum() == 0)) {
			k = k.withAssumption("A goal saved with 0 weekly hours is counted as needing no weekly time.");
		}
		return k;
	}

	/** REPEATABLE_READ because the personal snapshot is several reads that must describe one moment. */
	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public SimulationModel assemble(UUID entityId) {
		if (entityId == null) {
			return fromSnapshot(conflictService.loadSnapshot(), "Your plan");
		}
		UUID userId = currentUser.requireUserId();
		PlanningEntity entity = entities.findByIdAndOwnerUserId(entityId, userId)
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ENTITY_NOT_FOUND", "Entity not found."));
		return fromItems(entity, items.findByEntityIdAndOwnerUserIdOrderByKindAscNameAsc(entityId, userId));
	}

	/** The kind of the entity (INDIVIDUAL when {@code entityId} is null), checked against ownership. */
	@Transactional(readOnly = true)
	public DomainConfiguration domainOf(UUID entityId) {
		if (entityId == null) {
			return DomainConfiguration.INDIVIDUAL;
		}
		UUID userId = currentUser.requireUserId();
		return entities.findByIdAndOwnerUserId(entityId, userId)
				.map(e -> DomainConfiguration.valueOf(e.getEntityType()))
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ENTITY_NOT_FOUND", "Entity not found."));
	}

	public static SimulationModel fromSnapshot(Snapshot snapshot, String name) {
		List<Commitment> commitments = new ArrayList<>();
		for (ScheduleEvent e : snapshot.events()) {
			boolean fixed = "FIXED".equals(e.getEventType()) && !"CANCELLED".equals(e.getStatus());
			Integer start = e.getStartTime() == null ? null : e.getStartTime().getHour() * 60 + e.getStartTime().getMinute();
			commitments.add(new Commitment("event:" + e.getId(), e.getTitle(), PlanningCalculator.weeklyMinutes(e),
					fixed && e.getDayOfWeek() != null ? Integer.valueOf(e.getDayOfWeek()) : null, fixed ? start : null,
					fixed ? e.getDurationMinutes() : null, fixed));
		}
		List<Objective> objectives = new ArrayList<>();
		for (LifeGoal g : snapshot.goals()) {
			List<String> deps = snapshot.dependencies().stream()
					.filter(d -> d.getGoal().getId().equals(g.getId()))
					.map(GoalDependency::getDependsOnGoal).map(p -> "goal:" + p.getId()).toList();
			objectives.add(new Objective("goal:" + g.getId(), g.getTitle(), g.getPriority(), g.getStatus(), g.getTargetDate(),
					g.getRequiredWeeklyHours(), g.getEstimatedBudget(), g.getProgressPercent(), deps));
		}
		return new SimulationModel(DomainConfiguration.INDIVIDUAL, name, snapshot.weeklyCapacityHours(), commitments, objectives,
				snapshot.monthlyIncome(), snapshot.monthlyExpenses(), snapshot.savingsTarget(), List.of());
	}

	public static KnownModel fromItemsKnown(PlanningEntity entity, List<EntityItem> all) {
		boolean capacity = false;
		boolean inflow = false;
		boolean outflow = false;
		boolean reserve = false;
		boolean objectives = false;
		java.util.Set<String> hoursUnknown = new java.util.LinkedHashSet<>();
		java.util.Set<String> costUnknown = new java.util.LinkedHashSet<>();
		for (EntityItem i : all) {
			switch (i.getKind()) {
				case "CAPACITY" -> capacity = true;
				case "INFLOW" -> inflow = true;
				case "OUTFLOW" -> outflow = true;
				case "RESERVE" -> reserve = true;
				case "OBJECTIVE" -> {
					if (PlanningCalculator.isActiveStatus(i.getStatus() == null ? "PLANNING" : i.getStatus())) {
						objectives = true;
						if (i.getHours() == null) {
							hoursUnknown.add("item:" + i.getId());
						}
						if (i.getAmount() == null) {
							costUnknown.add("item:" + i.getId());
						}
					}
				}
				default -> { }
			}
		}
		return new KnownModel(fromItems(entity, all), new InputKnowledge(capacity, inflow, outflow, reserve, objectives, hoursUnknown, costUnknown, java.util.List.of()));
	}

	public static SimulationModel fromItems(PlanningEntity entity, List<EntityItem> all) {
		BigDecimal capacity = BigDecimal.ZERO;
		BigDecimal inflow = BigDecimal.ZERO;
		BigDecimal outflow = BigDecimal.ZERO;
		BigDecimal reserve = BigDecimal.ZERO;
		List<Commitment> commitments = new ArrayList<>();
		List<Objective> objectives = new ArrayList<>();
		List<RiskFactor> risks = new ArrayList<>();
		for (EntityItem i : all) {
			switch (i.getKind()) {
				case "CAPACITY" -> capacity = capacity.add(nz(i.getHours()));
				case "COMMITMENT" -> commitments.add(Commitment.ofWeeklyHours("item:" + i.getId(), i.getName(), nz(i.getHours())));
				case "INFLOW" -> inflow = inflow.add(nz(i.getAmount()));
				case "OUTFLOW" -> outflow = outflow.add(nz(i.getAmount()));
				case "RESERVE" -> reserve = reserve.add(nz(i.getAmount()));
				case "OBJECTIVE" -> objectives.add(new Objective("item:" + i.getId(), i.getName(), i.getPriority(), i.getStatus(),
						i.getTargetDate(), nz(i.getHours()), nz(i.getAmount()), nz(i.getProgressPercent()),
						i.getDependsOnItemId() == null ? List.of() : List.of("item:" + i.getDependsOnItemId())));
				case "RISK" -> risks.add(new RiskFactor("item:" + i.getId(), i.getName(), i.getProbability(), nz(i.getAmount()), nz(i.getHours())));
				default -> { }
			}
		}
		return new SimulationModel(DomainConfiguration.valueOf(entity.getEntityType()), entity.getName(), capacity, commitments,
				objectives, inflow, outflow, reserve, risks);
	}

	private static BigDecimal nz(BigDecimal v) {
		return v == null ? BigDecimal.ZERO : v;
	}
}
