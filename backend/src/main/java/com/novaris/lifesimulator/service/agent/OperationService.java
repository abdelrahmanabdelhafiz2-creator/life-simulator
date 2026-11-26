package com.novaris.lifesimulator.service.agent;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.novaris.lifesimulator.dto.agent.AgentDtos.OperationProposal;
import com.novaris.lifesimulator.dto.agent.AgentDtos.OperationView;
import com.novaris.lifesimulator.dto.budget.BudgetEntryRequest;
import com.novaris.lifesimulator.dto.budget.BudgetEntryResponse;
import com.novaris.lifesimulator.dto.entity.EntityDtos.EntityRequest;
import com.novaris.lifesimulator.dto.entity.EntityDtos.ItemRequest;
import com.novaris.lifesimulator.dto.entity.EntityDtos.ItemResponse;
import com.novaris.lifesimulator.dto.goal.GoalRequest;
import com.novaris.lifesimulator.dto.goal.GoalResponse;
import com.novaris.lifesimulator.dto.user.PreferencesRequest;
import com.novaris.lifesimulator.dto.user.PreferencesResponse;
import com.novaris.lifesimulator.entity.AgentOperation;
import com.novaris.lifesimulator.entity.ScheduleEvent;
import com.novaris.lifesimulator.exception.ApiException;
import com.novaris.lifesimulator.repository.AgentOperationRepository;
import com.novaris.lifesimulator.security.CurrentUserService;
import com.novaris.lifesimulator.service.BudgetService;
import com.novaris.lifesimulator.service.LifeGoalService;
import com.novaris.lifesimulator.service.PlanningEntityService;
import com.novaris.lifesimulator.service.ScheduleEventService;
import com.novaris.lifesimulator.service.UserService;
import com.novaris.lifesimulator.service.agent.OperationParser.Fact;
import com.novaris.lifesimulator.service.agent.OperationParser.Parsed;
import com.novaris.lifesimulator.service.agent.OperationParser.Rejected;
import com.novaris.lifesimulator.service.agent.OperationParser.Type;

import tools.jackson.databind.JsonNode;

/**
 * Turns what the Agent proposes during a conversation into saved data, safely.
 *
 * <p>The model never writes to the database. For every proposal this service (1) checks the operation is allowed for
 * the subject of the conversation, (2) validates every field with {@link OperationParser}, (3) detects duplicates and
 * corrections of what is already saved, (4) checks that every number comes from the user's own words, and then either
 * (5a) applies a plain <i>create</i> through the same services the screens use, under the authenticated account, or
 * (5b) keeps it as a pending draft that needs the user's explicit confirmation. Updates, deletions, preference changes
 * and anything the user did not state are always pending. Every proposal leaves a row in {@code agent_operations}.
 */
@Service
public class OperationService {

	private static final Logger log = LoggerFactory.getLogger(OperationService.class);
	private static final Set<String> CERTAINTIES = Set.of("CONFIRMED", "ESTIMATE", "PREFERENCE", "ASSUMPTION");
	public static final int MAX_PROPOSALS_PER_TURN = 12;

	private final AgentOperationRepository operations;
	private final CurrentUserService currentUser;
	private final LifeGoalService goals;
	private final ScheduleEventService events;
	private final BudgetService budget;
	private final UserService users;
	private final PlanningEntityService entities;
	private final Validator validator;
	private final TransactionTemplate tx;
	private final TransactionTemplate txNew;

	public OperationService(AgentOperationRepository operations, CurrentUserService currentUser, LifeGoalService goals,
			ScheduleEventService events, BudgetService budget, UserService users, PlanningEntityService entities,
			Validator validator, PlatformTransactionManager transactionManager) {
		this.operations = operations;
		this.currentUser = currentUser;
		this.goals = goals;
		this.events = events;
		this.budget = budget;
		this.users = users;
		this.entities = entities;
		this.validator = validator;
		this.tx = new TransactionTemplate(transactionManager);
		this.txNew = new TransactionTemplate(transactionManager);
		this.txNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
	}

	/** Not transactional: each proposal commits or fails on its own, so one bad proposal cannot undo the others. */
	public List<OperationView> process(UUID conversationId, UUID entityId, List<OperationProposal> proposals, List<String> userTexts) {
		UUID userId = currentUser.requireUserId();
		Set<BigDecimal> userNumbers = new HashSet<>();
		for (String text : userTexts) {
			userNumbers.addAll(NumberText.numbers(text, true));
		}
		List<OperationView> out = new ArrayList<>();
		int count = 0;
		for (OperationProposal proposal : proposals == null ? List.<OperationProposal>of() : proposals) {
			if (++count > MAX_PROPOSALS_PER_TURN) {
				out.add(record(userId, conversationId, entityId, "TOO_MANY", "FAILED", "ASSUMPTION", "{}", "More changes than allowed in one turn",
						null, "At most " + MAX_PROPOSALS_PER_TURN + " changes are handled per message. Ask again for the rest."));
				break;
			}
			out.add(handle(userId, conversationId, entityId, proposal, userNumbers));
		}
		return out;
	}

	private OperationView handle(UUID userId, UUID conversationId, UUID entityId, OperationProposal proposal, Set<BigDecimal> userNumbers) {
		String rawOp = proposal.op() == null ? "UNKNOWN" : truncate(proposal.op().trim(), 40);
		String certainty = proposal.certainty() != null && CERTAINTIES.contains(proposal.certainty().trim().toUpperCase(Locale.ROOT))
				? proposal.certainty().trim().toUpperCase(Locale.ROOT) : "ASSUMPTION";
		Type type;
		Parsed parsed;
		try {
			type = OperationParser.typeOf(proposal.op());
			boolean allowed = type == Type.CREATE_ENTITY || (entityId == null ? type.forIndividual() : type.forEntity());
			if (!allowed) {
				throw new Rejected(entityId == null
						? "That operation belongs to a company or platform, but this conversation is about your own plan."
						: "That operation belongs to your own plan, but this conversation is about a company or platform.");
			}
			parsed = OperationParser.parse(type, proposal.fields());
		}
		catch (Rejected e) {
			return record(userId, conversationId, entityId, rawOp, "FAILED", certainty, "{}", "Could not use \"" + rawOp + "\"", null, e.getMessage());
		}

		try {
			Duplicate duplicate = findDuplicate(type, parsed, entityId);
			if (duplicate.kind == Duplicate.Kind.SAME) {
				return record(userId, conversationId, entityId, type.name(), "SKIPPED_DUPLICATE", certainty, AgentJson.write(parsed.payload()),
						parsed.summary(), duplicate.existingRef, duplicate.message);
			}
			if (duplicate.kind == Duplicate.Kind.CHANGED) {
				// The user restated something that is saved with different values: that is a correction, which is
				// always a pending update of the existing record (never a second record, never a silent overwrite).
				type = duplicate.updateType;
				parsed = duplicate.updated;
			}
		}
		catch (ApiException e) {
			return record(userId, conversationId, entityId, type.name(), "FAILED", certainty, "{}", parsed.summary(), null, e.getMessage());
		}

		List<String> ungrounded = new ArrayList<>();
		for (Fact fact : parsed.facts()) {
			if (!grounded(fact, userNumbers)) {
				ungrounded.add(fact.field() + " " + fact.value().stripTrailingZeros().toPlainString());
			}
		}
		String reason = null;
		if (type.changesExisting()) {
			reason = type == Type.DELETE_ENTITY_ITEM ? "Deleting needs your confirmation."
					: "Changing something that is already saved needs your confirmation.";
		}
		else if ("ASSUMPTION".equals(certainty)) {
			reason = "This was inferred rather than stated by you, so it needs your confirmation.";
		}
		else if (!ungrounded.isEmpty()) {
			reason = "You did not state " + String.join(", ", ungrounded) + " in this conversation, so it needs your confirmation.";
		}
		String payload = AgentJson.write(parsed.payload());
		if (reason != null) {
			return record(userId, conversationId, entityId, type.name(), "PENDING_CONFIRMATION", certainty, payload, parsed.summary(), null, reason);
		}

		final Type finalType = type;
		final Parsed finalParsed = parsed;
		final String finalCertainty = certainty;
		try {
			return tx.execute(status -> {
				String ref = apply(finalType, finalParsed, entityId, finalCertainty);
				return record(userId, conversationId, entityId, finalType.name(), "APPLIED", finalCertainty, payload, finalParsed.summary(), ref,
						"Saved.");
			});
		}
		catch (ApiException e) {
			return record(userId, conversationId, entityId, type.name(), "FAILED", certainty, payload, parsed.summary(), null, e.getMessage());
		}
		catch (RuntimeException e) {
			log.warn("agent_operation_failed type={} error={}", type, e.getClass().getSimpleName());
			return record(userId, conversationId, entityId, type.name(), "FAILED", certainty, payload, parsed.summary(), null,
					"This could not be saved.");
		}
	}

	/* ---------- confirmation ---------- */

	public OperationView confirm(UUID operationId) {
		UUID userId = currentUser.requireUserId();
		return tx.execute(status -> {
			AgentOperation op = lockPending(operationId, userId);
			try {
				Type type = OperationParser.typeOf(op.getOpType());
				JsonNode fields = AgentJson.MAPPER.readTree(op.getPayload());
				Parsed parsed = OperationParser.parse(type, fields);
				// The change runs in its own transaction so a refusal by the business rules cannot poison this one.
				String ref = txNew.execute(inner -> apply(type, parsed, op.getEntityId(), op.getCertainty()));
				op.setStatus("APPLIED");
				op.setResultRef(ref);
				op.setMessage("Confirmed by you and saved.");
			}
			catch (Rejected | ApiException e) {
				op.setStatus("FAILED");
				op.setMessage(e.getMessage());
			}
			catch (RuntimeException e) {
				log.warn("agent_operation_confirm_failed id={} error={}", operationId, e.getClass().getSimpleName());
				op.setStatus("FAILED");
				op.setMessage("This could not be saved.");
			}
			op.setResolvedAt(Instant.now());
			return toView(operations.saveAndFlush(op));
		});
	}

	public OperationView reject(UUID operationId) {
		UUID userId = currentUser.requireUserId();
		return tx.execute(status -> {
			AgentOperation op = lockPending(operationId, userId);
			op.setStatus("REJECTED");
			op.setMessage("Dismissed by you. Nothing was changed.");
			op.setResolvedAt(Instant.now());
			return toView(operations.saveAndFlush(op));
		});
	}

	private AgentOperation lockPending(UUID operationId, UUID userId) {
		AgentOperation op = operations.findByIdAndOwnerUserIdForUpdate(operationId, userId)
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "OPERATION_NOT_FOUND", "Operation not found."));
		if (!"PENDING_CONFIRMATION".equals(op.getStatus())) {
			throw new ApiException(HttpStatus.CONFLICT, "OPERATION_NOT_PENDING", "This change was already " + op.getStatus().toLowerCase(Locale.ROOT).replace('_', ' ') + ".");
		}
		return op;
	}

	/* ---------- applying ---------- */

	/** Performs the change through the same service the screens use and returns the id of the record. */
	private String apply(Type type, Parsed parsed, UUID entityId, String certainty) {
		Map<String, Object> p = parsed.payload();
		switch (type) {
			case CREATE_GOAL: {
				GoalRequest request = new GoalRequest(str(p, "title"), str(p, "description"), or(str(p, "category"), "Personal"),
						or(str(p, "priority"), "MEDIUM"), LocalDate.parse(str(p, "targetDate")), or(dec(p, "requiredWeeklyHours"), BigDecimal.ZERO),
						or(dec(p, "estimatedBudget"), BigDecimal.ZERO), or(str(p, "status"), "PLANNING"), or(dec(p, "progressPercent"), BigDecimal.ZERO));
				validate(request);
				return goals.create(request).id().toString();
			}
			case UPDATE_GOAL: {
				UUID id = UUID.fromString(str(p, "id"));
				GoalResponse cur = goals.get(id);
				GoalRequest request = new GoalRequest(or(str(p, "title"), cur.title()), p.containsKey("description") ? str(p, "description") : cur.description(),
						or(str(p, "category"), cur.category()), or(str(p, "priority"), cur.priority()),
						p.containsKey("targetDate") ? LocalDate.parse(str(p, "targetDate")) : cur.targetDate(),
						or(dec(p, "requiredWeeklyHours"), cur.requiredWeeklyHours()), or(dec(p, "estimatedBudget"), cur.estimatedBudget()),
						or(str(p, "status"), cur.status()), or(dec(p, "progressPercent"), cur.progressPercent()));
				validate(request);
				return goals.update(id, request).id().toString();
			}
			case CREATE_EVENT: {
				ScheduleEvent e = new ScheduleEvent();
				e.setTitle(str(p, "title"));
				e.setDayOfWeek(((Number) p.get("dayOfWeek")).shortValue());
				e.setStartTime(LocalTime.parse(str(p, "startTime")));
				e.setDurationMinutes(((Number) p.get("durationMinutes")).intValue());
				e.setRecurrence(or(str(p, "recurrence"), "WEEKLY"));
				e.setEventType(or(str(p, "eventType"), "FIXED"));
				e.setCategory(or(str(p, "category"), "Personal"));
				e.setPriority(or(str(p, "priority"), "MEDIUM"));
				e.setStatus("SCHEDULED");
				return events.create(e).getId().toString();
			}
			case CREATE_INCOME, CREATE_EXPENSE: {
				BudgetEntryRequest request = new BudgetEntryRequest(str(p, "title"), dec(p, "amount"), str(p, "frequency"),
						or(str(p, "category"), "Other"), LocalDate.now());
				validate(request);
				BudgetEntryResponse saved = type == Type.CREATE_INCOME ? budget.createIncome(request) : budget.createExpense(request);
				return saved.id().toString();
			}
			case SET_PREFERENCES: {
				PreferencesResponse cur = users.preferences();
				PreferencesRequest request = new PreferencesRequest(cur.theme(), cur.language(), cur.notificationsEnabled(),
						or(dec(p, "weeklyCapacityHours"), cur.weeklyCapacityHours()), or(dec(p, "savingsTarget"), cur.savingsTarget()));
				validate(request);
				users.updatePreferences(request);
				return "preferences";
			}
			case CREATE_ENTITY: {
				EntityRequest request = new EntityRequest(str(p, "name"), str(p, "entityType"), str(p, "description"));
				validate(request);
				return entities.create(request).id().toString();
			}
			case CREATE_ENTITY_ITEM: {
				requireEntity(entityId);
				ItemRequest request = itemRequest(entityId, p, null, certainty);
				validate(request);
				return entities.createItem(entityId, request).id().toString();
			}
			case UPDATE_ENTITY_ITEM: {
				requireEntity(entityId);
				ItemResponse cur = locateItem(entityId, p);
				ItemRequest request = itemRequest(entityId, p, cur, certainty);
				validate(request);
				return entities.updateItem(entityId, cur.id(), request).id().toString();
			}
			case DELETE_ENTITY_ITEM: {
				requireEntity(entityId);
				ItemResponse cur = locateItem(entityId, p);
				entities.deleteItem(entityId, cur.id());
				return cur.id().toString();
			}
			default:
				throw new ApiException(HttpStatus.BAD_REQUEST, "UNSUPPORTED_OPERATION", "That operation is not supported.");
		}
	}

	private ItemRequest itemRequest(UUID entityId, Map<String, Object> p, ItemResponse cur, String certainty) {
		UUID dependsOn = cur == null ? null : cur.dependsOnItemId();
		if (p.get("dependsOn") != null) {
			dependsOn = entities.findByKindAndName(entityId, "OBJECTIVE", str(p, "dependsOn")).map(ItemResponse::id)
					.orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ENTITY_DATA",
							"There is no objective named \"" + str(p, "dependsOn") + "\" to depend on."));
		}
		return new ItemRequest(
				cur == null ? str(p, "kind") : cur.kind(),
				cur == null ? str(p, "name") : or(str(p, "name"), cur.name()),
				or(dec(p, "amount"), cur == null ? null : cur.amount()),
				or(dec(p, "hours"), cur == null ? null : cur.hours()),
				or(str(p, "priority"), cur == null ? null : cur.priority()),
				or(str(p, "status"), cur == null ? null : cur.status()),
				p.containsKey("targetDate") ? LocalDate.parse(str(p, "targetDate")) : cur == null ? null : cur.targetDate(),
				or(dec(p, "progressPercent"), cur == null ? null : cur.progressPercent()),
				or(dec(p, "probability"), cur == null ? null : cur.probability()),
				dependsOn, certainty, or(str(p, "notes"), cur == null ? null : cur.notes()));
	}

	private ItemResponse locateItem(UUID entityId, Map<String, Object> p) {
		List<ItemResponse> all = entities.listItems(entityId);
		if (p.get("id") != null) {
			return all.stream().filter(i -> i.id().toString().equals(str(p, "id"))).findFirst()
					.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ENTITY_ITEM_NOT_FOUND", "Item not found."));
		}
		return entities.findByKindAndName(entityId, str(p, "kind"), str(p, "name"))
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "ENTITY_ITEM_NOT_FOUND", "There is no such item to change."));
	}

	private static void requireEntity(UUID entityId) {
		if (entityId == null) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "ENTITY_REQUIRED", "This change needs a company or platform conversation.");
		}
	}

	private <T> void validate(T request) {
		Set<ConstraintViolation<T>> violations = validator.validate(request);
		if (!violations.isEmpty()) {
			List<String> messages = new ArrayList<>();
			violations.forEach(v -> messages.add(v.getPropertyPath() + " " + v.getMessage()));
			java.util.Collections.sort(messages);
			throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_OPERATION", "Invalid value: " + String.join("; ", messages) + ".");
		}
	}

	/* ---------- duplicates and corrections ---------- */

	private static final class Duplicate {
		enum Kind { NONE, SAME, CHANGED }

		final Kind kind;
		final String message;
		final String existingRef;
		final Type updateType;
		final Parsed updated;

		Duplicate(Kind kind, String message, String existingRef, Type updateType, Parsed updated) {
			this.kind = kind;
			this.message = message;
			this.existingRef = existingRef;
			this.updateType = updateType;
			this.updated = updated;
		}

		static final Duplicate NONE = new Duplicate(Kind.NONE, null, null, null, null);

		static Duplicate same(String message, String ref) {
			return new Duplicate(Kind.SAME, message, ref, null, null);
		}
	}

	private Duplicate findDuplicate(Type type, Parsed parsed, UUID entityId) {
		Map<String, Object> p = parsed.payload();
		switch (type) {
			case CREATE_GOAL: {
				GoalResponse hit = goals.list(null).stream().filter(g -> g.title().equalsIgnoreCase(str(p, "title"))).findFirst().orElse(null);
				if (hit == null) {
					return Duplicate.NONE;
				}
				Map<String, Object> changes = new LinkedHashMap<>();
				changes.put("id", hit.id().toString());
				diff(changes, "targetDate", p, hit.targetDate() == null ? null : hit.targetDate().toString());
				diffDec(changes, "requiredWeeklyHours", p, hit.requiredWeeklyHours());
				diffDec(changes, "estimatedBudget", p, hit.estimatedBudget());
				diff(changes, "priority", p, hit.priority());
				diff(changes, "status", p, hit.status());
				diffDec(changes, "progressPercent", p, hit.progressPercent());
				if (changes.size() == 1) {
					return Duplicate.same("You already have this goal.", hit.id().toString());
				}
				return changed(Type.UPDATE_GOAL, changes);
			}
			case CREATE_INCOME, CREATE_EXPENSE: {
				List<BudgetEntryResponse> existing = type == Type.CREATE_INCOME ? budget.listIncome() : budget.listExpenses();
				BudgetEntryResponse hit = existing.stream().filter(e -> e.title().equalsIgnoreCase(str(p, "title"))).findFirst().orElse(null);
				if (hit == null) {
					return Duplicate.NONE;
				}
				boolean sameValues = hit.amount().compareTo(dec(p, "amount")) == 0 && hit.frequency().equals(str(p, "frequency"));
				return Duplicate.same(sameValues ? "This entry is already saved."
						: "An entry with this name already exists (" + hit.amount().toPlainString() + " " + hit.frequency().toLowerCase(Locale.ROOT)
						+ "). To change it, edit it on the Budget page.", hit.id().toString());
			}
			case CREATE_EVENT: {
				ScheduleEvent hit = events.listByOwner().stream().filter(e -> e.getTitle().equalsIgnoreCase(str(p, "title"))
						&& e.getDayOfWeek().intValue() == ((Number) p.get("dayOfWeek")).intValue()
						&& e.getStartTime().equals(LocalTime.parse(str(p, "startTime")))).findFirst().orElse(null);
				return hit == null ? Duplicate.NONE : Duplicate.same("This commitment is already in your schedule.", hit.getId().toString());
			}
			case CREATE_ENTITY: {
				var hit = entities.list().stream().filter(e -> e.name().equalsIgnoreCase(str(p, "name"))).findFirst().orElse(null);
				return hit == null ? Duplicate.NONE : Duplicate.same("You already have an entity with this name.", hit.id().toString());
			}
			case CREATE_ENTITY_ITEM: {
				requireEntity(entityId);
				ItemResponse hit = entities.findByKindAndName(entityId, str(p, "kind"), str(p, "name")).orElse(null);
				if (hit == null) {
					return Duplicate.NONE;
				}
				Map<String, Object> changes = new LinkedHashMap<>();
				changes.put("kind", hit.kind());
				changes.put("name", hit.name());
				changes.put("id", hit.id().toString());
				diffDec(changes, "amount", p, hit.amount());
				diffDec(changes, "hours", p, hit.hours());
				diffDec(changes, "progressPercent", p, hit.progressPercent());
				diffDec(changes, "probability", p, hit.probability());
				diff(changes, "priority", p, hit.priority());
				diff(changes, "status", p, hit.status());
				diff(changes, "targetDate", p, hit.targetDate() == null ? null : hit.targetDate().toString());
				if (changes.size() == 3) {
					return Duplicate.same("This item is already saved.", hit.id().toString());
				}
				return changed(Type.UPDATE_ENTITY_ITEM, changes);
			}
			default:
				return Duplicate.NONE;
		}
	}

	private Duplicate changed(Type updateType, Map<String, Object> changes) {
		Parsed updated = OperationParser.parse(updateType, AgentJson.tree(changes));
		return new Duplicate(Duplicate.Kind.CHANGED, null, null, updateType, updated);
	}

	private static void diff(Map<String, Object> changes, String key, Map<String, Object> proposed, String existing) {
		Object value = proposed.get(key);
		if (value != null && !String.valueOf(value).equalsIgnoreCase(existing == null ? "" : existing)) {
			changes.put(key, value);
		}
	}

	private static void diffDec(Map<String, Object> changes, String key, Map<String, Object> proposed, BigDecimal existing) {
		Object value = proposed.get(key);
		if (value instanceof BigDecimal b && (existing == null || b.compareTo(existing) != 0)) {
			changes.put(key, b);
		}
	}

	/* ---------- grounding ---------- */

	/** A number counts as the user's own when it appears in what the user wrote (digits, words, k suffix, hours for minutes). */
	static boolean grounded(Fact fact, Set<BigDecimal> userNumbers) {
		BigDecimal v = fact.value();
		return switch (fact.unit()) {
			case MONEY, HOURS, PERCENT -> NumberText.contains(userNumbers, v);
			case MINUTES -> NumberText.contains(userNumbers, v)
					|| NumberText.contains(userNumbers, v.divide(BigDecimal.valueOf(60), 4, java.math.RoundingMode.HALF_UP));
			case PROBABILITY -> NumberText.contains(userNumbers, v) || NumberText.contains(userNumbers, v.multiply(BigDecimal.valueOf(100)));
		};
	}

	/* ---------- persistence of the audit row ---------- */

	private OperationView record(UUID userId, UUID conversationId, UUID entityId, String opType, String status, String certainty, String payload,
			String summary, String ref, String message) {
		AgentOperation op = new AgentOperation();
		op.setOwnerUserId(userId);
		op.setConversationId(conversationId);
		op.setEntityId(entityId);
		op.setOpType(truncate(opType, 40));
		op.setStatus(status);
		op.setCertainty(certainty);
		op.setPayload(payload);
		op.setSummary(truncate(summary, 500));
		op.setResultRef(ref == null ? null : truncate(ref, 100));
		op.setMessage(message);
		if (!"PENDING_CONFIRMATION".equals(status)) {
			op.setResolvedAt(Instant.now());
		}
		return toView(operations.saveAndFlush(op));
	}

	static OperationView toView(AgentOperation o) {
		return new OperationView(o.getId(), o.getOpType(), o.getStatus(), o.getCertainty(), o.getSummary(), o.getResultRef(), o.getMessage(),
				o.getCreatedAt(), o.getResolvedAt());
	}

	/* ---------- small helpers ---------- */

	private static String str(Map<String, Object> p, String key) {
		Object v = p.get(key);
		return v == null ? null : v.toString();
	}

	private static BigDecimal dec(Map<String, Object> p, String key) {
		Object v = p.get(key);
		return v == null ? null : v instanceof BigDecimal b ? b : new BigDecimal(v.toString());
	}

	private static <T> T or(T value, T fallback) {
		return value != null ? value : fallback;
	}

	private static String truncate(String s, int max) {
		return s == null ? null : s.length() > max ? s.substring(0, max) : s;
	}
}
