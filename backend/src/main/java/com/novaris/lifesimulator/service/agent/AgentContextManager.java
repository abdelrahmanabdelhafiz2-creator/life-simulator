package com.novaris.lifesimulator.service.agent;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.novaris.lifesimulator.entity.EntityItem;
import com.novaris.lifesimulator.entity.ExpenseEntry;
import com.novaris.lifesimulator.entity.IncomeEntry;
import com.novaris.lifesimulator.entity.LifeGoal;
import com.novaris.lifesimulator.entity.PlanningEntity;
import com.novaris.lifesimulator.entity.ScheduleEvent;
import com.novaris.lifesimulator.exception.ApiException;
import com.novaris.lifesimulator.repository.AgentOperationRepository;
import com.novaris.lifesimulator.repository.EntityItemRepository;
import com.novaris.lifesimulator.repository.ExpenseEntryRepository;
import com.novaris.lifesimulator.repository.IncomeEntryRepository;
import com.novaris.lifesimulator.repository.LifeGoalRepository;
import com.novaris.lifesimulator.repository.PlanningEntityRepository;
import com.novaris.lifesimulator.repository.ScheduleEventRepository;
import com.novaris.lifesimulator.security.CurrentUserService;
import com.novaris.lifesimulator.service.BudgetService;
import com.novaris.lifesimulator.service.DecisionHistoryService;
import com.novaris.lifesimulator.service.simulation.DomainConfiguration;

/**
 * Decides what the model gets to see. Everything is read for the authenticated user only (and, for an entity, only after
 * its ownership is checked), summarised compactly, and capped, so a long history or a large plan never turns into an
 * unbounded prompt. It never includes e-mail addresses, names, credentials, security answers or other accounts' data.
 */
@Service
public class AgentContextManager {

	/** Hard cap on the serialized context. Lists are shortened until it fits. */
	static final int MAX_CONTEXT_CHARS = 16_000;
	private static final int[] LIST_LIMITS = {25, 12, 6, 3};

	public record Context(String json, List<String> sections, DomainConfiguration subject, String subjectName, boolean truncated) {
	}

	private final LifeGoalRepository goals;
	private final ScheduleEventRepository events;
	private final IncomeEntryRepository incomes;
	private final ExpenseEntryRepository expenses;
	private final EntityItemRepository items;
	private final PlanningEntityRepository entities;
	private final AgentOperationRepository operations;
	private final BudgetService budget;
	private final DecisionHistoryService history;
	private final CurrentUserService currentUser;
	private final Clock clock;

	public AgentContextManager(LifeGoalRepository goals, ScheduleEventRepository events, IncomeEntryRepository incomes,
			ExpenseEntryRepository expenses, EntityItemRepository items, PlanningEntityRepository entities,
			AgentOperationRepository operations, BudgetService budget, DecisionHistoryService history, CurrentUserService currentUser,
			Clock clock) {
		this.goals = goals;
		this.events = events;
		this.incomes = incomes;
		this.expenses = expenses;
		this.items = items;
		this.entities = entities;
		this.operations = operations;
		this.budget = budget;
		this.history = history;
		this.currentUser = currentUser;
		this.clock = clock;
	}

	/** Context for planning an analysis: the same data plus the user's most recent analyses. */
	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public Context analysisContext(UUID entityId, UUID conversationId) {
		return build(entityId, conversationId, true, Map.of());
	}

	/** As above, plus sections the caller computed (for example which inputs are unknown). */
	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public Context analysisContext(UUID entityId, UUID conversationId, Map<String, Object> extra) {
		return build(entityId, conversationId, true, extra);
	}

	private Context build(UUID entityId, UUID conversationId, boolean withHistory, Map<String, Object> extra) {
		UUID userId = currentUser.requireUserId();
		for (int attempt = 0; attempt < LIST_LIMITS.length; attempt++) {
			int limit = LIST_LIMITS[attempt];
			List<String> sections = new ArrayList<>();
			Map<String, Object> ctx = new LinkedHashMap<>();
			ctx.put("today", LocalDate.now(clock).toString());
			ctx.putAll(extra);
			DomainConfiguration subject;
			String name;
			boolean[] truncated = {attempt > 0};
			if (entityId == null) {
				subject = DomainConfiguration.INDIVIDUAL;
				name = "Your plan";
				ctx.put("subject", Map.of("kind", "INDIVIDUAL", "name", name));
				individualData(userId, limit, ctx, sections, truncated);
			}
			else {
				PlanningEntity entity = entities.findByIdAndOwnerUserId(entityId, userId)
						.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ENTITY_NOT_FOUND", "Entity not found."));
				subject = DomainConfiguration.valueOf(entity.getEntityType());
				name = entity.getName();
				Map<String, Object> s = new LinkedHashMap<>();
				s.put("kind", entity.getEntityType());
				s.put("name", entity.getName());
				s.put("entityId", entity.getId().toString());
				s.put("description", entity.getDescription());
				ctx.put("subject", s);
				entityData(userId, entityId, Math.max(limit * 2, 6), ctx, sections, truncated);
			}
			if (conversationId != null) {
				List<Map<String, Object>> pending = new ArrayList<>();
				operations.findByConversationIdAndOwnerUserIdOrderByCreatedAtAsc(conversationId, userId).stream()
						.filter(o -> "PENDING_CONFIRMATION".equals(o.getStatus())).limit(limit).forEach(o -> {
							Map<String, Object> row = new LinkedHashMap<>();
							row.put("operation", o.getOpType());
							row.put("summary", o.getSummary());
							pending.add(row);
						});
				if (!pending.isEmpty()) {
					ctx.put("changesWaitingForUserConfirmation", pending);
					sections.add("pending changes");
				}
			}
			if (withHistory) {
				ctx.put("recentAnalyses", history.recentRuns(Math.min(3, limit)).stream().map(r -> {
					Map<String, Object> row = new LinkedHashMap<>();
					row.put("objective", r.objective());
					row.put("capability", r.capability());
					row.put("createdAt", r.createdAt().toString());
					return row;
				}).toList());
				sections.add("recent analyses");
			}
			String json = AgentJson.write(ctx);
			if (json.length() <= MAX_CONTEXT_CHARS || attempt == LIST_LIMITS.length - 1) {
				return new Context(json, sections, subject, name, truncated[0]);
			}
		}
		throw new IllegalStateException("unreachable");
	}

	private void individualData(UUID userId, int limit, Map<String, Object> ctx, List<String> sections, boolean[] truncated) {
		Map<String, Object> prefs = new LinkedHashMap<>();
		prefs.put("weeklyCapacityHours", budget.getUserWeeklyCapacityHours());
		prefs.put("savingsTarget", budget.getUserSavingsTarget());
		ctx.put("preferences", prefs);
		sections.add("preferences");

		List<LifeGoal> allGoals = goals.findByOwner_Id(userId).stream().sorted(Comparator.comparing(LifeGoal::getTargetDate).thenComparing(LifeGoal::getTitle)).toList();
		ctx.put("goals", limited(allGoals, limit, truncated, g -> {
			Map<String, Object> row = new LinkedHashMap<>();
			row.put("id", g.getId().toString());
			row.put("title", g.getTitle());
			row.put("priority", g.getPriority());
			row.put("status", g.getStatus());
			row.put("targetDate", g.getTargetDate().toString());
			row.put("requiredWeeklyHours", g.getRequiredWeeklyHours());
			row.put("estimatedBudget", g.getEstimatedBudget());
			row.put("progressPercent", g.getProgressPercent());
			return row;
		}));
		sections.add("goals");

		List<ScheduleEvent> allEvents = events.findByOwner_Id(userId).stream()
				.sorted(Comparator.comparing(ScheduleEvent::getDayOfWeek).thenComparing(ScheduleEvent::getStartTime)).toList();
		ctx.put("schedule", limited(allEvents, limit, truncated, e -> {
			Map<String, Object> row = new LinkedHashMap<>();
			row.put("id", e.getId().toString());
			row.put("title", e.getTitle());
			row.put("dayOfWeek", e.getDayOfWeek());
			row.put("startTime", e.getStartTime().toString());
			row.put("durationMinutes", e.getDurationMinutes());
			row.put("recurrence", e.getRecurrence());
			row.put("eventType", e.getEventType());
			row.put("status", e.getStatus());
			return row;
		}));
		sections.add("schedule");

		ctx.put("income", limited(incomes.findByOwner_Id(userId).stream().sorted(Comparator.comparing(IncomeEntry::getTitle)).toList(), limit, truncated, i -> {
			Map<String, Object> row = new LinkedHashMap<>();
			row.put("title", i.getTitle());
			row.put("amount", i.getAmount());
			row.put("frequency", i.getFrequency());
			row.put("category", i.getCategory());
			return row;
		}));
		ctx.put("expenses", limited(expenses.findByOwner_Id(userId).stream().sorted(Comparator.comparing(ExpenseEntry::getTitle)).toList(), limit, truncated, x -> {
			Map<String, Object> row = new LinkedHashMap<>();
			row.put("title", x.getTitle());
			row.put("amount", x.getAmount());
			row.put("frequency", x.getFrequency());
			row.put("category", x.getCategory());
			return row;
		}));
		sections.add("income and expenses");
	}

	private void entityData(UUID userId, UUID entityId, int limit, Map<String, Object> ctx, List<String> sections, boolean[] truncated) {
		List<EntityItem> all = items.findByEntityIdAndOwnerUserIdOrderByKindAscNameAsc(entityId, userId);
		Map<UUID, String> names = new LinkedHashMap<>();
		all.forEach(i -> names.put(i.getId(), i.getName()));
		ctx.put("items", limited(all, limit, truncated, i -> {
			Map<String, Object> row = new LinkedHashMap<>();
			row.put("id", i.getId().toString());
			row.put("kind", i.getKind());
			row.put("name", i.getName());
			row.put("amount", i.getAmount());
			row.put("hours", i.getHours());
			row.put("priority", i.getPriority());
			row.put("status", i.getStatus());
			row.put("targetDate", i.getTargetDate() == null ? null : i.getTargetDate().toString());
			row.put("progressPercent", i.getProgressPercent());
			row.put("probability", i.getProbability());
			row.put("dependsOn", i.getDependsOnItemId() == null ? null : names.get(i.getDependsOnItemId()));
			row.put("certainty", i.getCertainty());
			return row;
		}));
		sections.add("entity items");
	}

	private static <T> List<Map<String, Object>> limited(List<T> all, int limit, boolean[] truncated, java.util.function.Function<T, Map<String, Object>> mapper) {
		List<Map<String, Object>> rows = new ArrayList<>();
		for (T item : all) {
			if (rows.size() >= limit) {
				truncated[0] = true;
				break;
			}
			rows.add(mapper.apply(item));
		}
		return rows;
	}
}
