package com.novaris.lifesimulator.service.decision;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.novaris.lifesimulator.dto.decision.DecisionInputDtos.ConflictResolution;
import com.novaris.lifesimulator.dto.decision.DecisionInputDtos.ConflictView;
import com.novaris.lifesimulator.dto.decision.DecisionInputDtos.EventView;
import com.novaris.lifesimulator.dto.decision.DecisionInputDtos.FieldEdit;
import com.novaris.lifesimulator.dto.decision.DecisionInputDtos.FieldView;
import com.novaris.lifesimulator.dto.decision.DecisionInputDtos.ItemAdd;
import com.novaris.lifesimulator.dto.decision.DecisionInputDtos.ItemView;
import com.novaris.lifesimulator.dto.decision.DecisionInputDtos.ManualUpdate;
import com.novaris.lifesimulator.dto.decision.DecisionInputDtos.RunView;
import com.novaris.lifesimulator.dto.decision.DecisionInputDtos.SnapshotView;
import com.novaris.lifesimulator.dto.decision.DecisionInputDtos.SyncView;
import com.novaris.lifesimulator.entity.AgentConversation;
import com.novaris.lifesimulator.entity.DecisionInput;
import com.novaris.lifesimulator.entity.DecisionInputConflict;
import com.novaris.lifesimulator.entity.DecisionInputEvent;
import com.novaris.lifesimulator.entity.DecisionInputItem;
import com.novaris.lifesimulator.entity.DecisionInputValue;
import com.novaris.lifesimulator.entity.ExtractionRun;
import com.novaris.lifesimulator.exception.ApiException;
import com.novaris.lifesimulator.repository.AgentConversationRepository;
import com.novaris.lifesimulator.repository.DecisionInputConflictRepository;
import com.novaris.lifesimulator.repository.DecisionInputEventRepository;
import com.novaris.lifesimulator.repository.DecisionInputItemRepository;
import com.novaris.lifesimulator.repository.DecisionInputRepository;
import com.novaris.lifesimulator.repository.DecisionInputValueRepository;
import com.novaris.lifesimulator.repository.ExtractionRunRepository;
import com.novaris.lifesimulator.repository.PlanningEntityRepository;
import com.novaris.lifesimulator.security.CurrentUserService;
import com.novaris.lifesimulator.service.decision.ApplyResult.Rejection;
import com.novaris.lifesimulator.service.decision.DecisionFields.Def;
import com.novaris.lifesimulator.service.decision.DecisionFields.FieldInput;
import com.novaris.lifesimulator.service.decision.DecisionFields.Rejected;
import com.novaris.lifesimulator.service.decision.DecisionFields.Scope;
import com.novaris.lifesimulator.service.decision.ProposedChange.Action;
import com.novaris.lifesimulator.service.decision.SheetData.Value;
import com.novaris.lifesimulator.service.simulation.CoverageAssessor;
import com.novaris.lifesimulator.service.simulation.DomainConfiguration;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The authoritative, persistent record of what the user has told Life Simulator about one decision. It is separate from
 * the chat transcript and from every provider: whichever model understood a message, the result lands here, and every
 * later model, the manual table and Analyze Now read the same sheet.
 *
 * <p>Rules this class enforces (see docs/DECISION_INPUT.md):
 * <ul>
 * <li>Unknown stays unknown. Only an explicit statement makes a value KNOWN, and an explicit zero is a known 0.</li>
 * <li>Every write happens under a row lock on the sheet header and increases the sheet {@code version}. A value remembers
 * the version it was written at; an extraction remembers the version its model saw. A value written after that point is
 * never overwritten by that extraction: a conflict is recorded for the user instead.</li>
 * <li>A chat statement that disagrees with a recorded value is applied only when it is an explicit correction. Otherwise
 * it becomes a conflict. A manual edit is always explicit and applies.</li>
 * <li>Every applied change is appended to the sheet's history.</li>
 * </ul>
 */
@Service
public class DecisionInputService {

	public static final int MAX_ITEMS = 60;
	public static final int MAX_ITEMS_PER_KIND = 30;
	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final DecisionInputRepository sheets;
	private final DecisionInputItemRepository items;
	private final DecisionInputValueRepository values;
	private final DecisionInputEventRepository events;
	private final DecisionInputConflictRepository conflicts;
	private final ExtractionRunRepository runs;
	private final AgentConversationRepository conversations;
	private final PlanningEntityRepository entities;
	private final CurrentUserService currentUser;
	private final Clock clock;
	private final TransactionTemplate tx;

	public DecisionInputService(DecisionInputRepository sheets, DecisionInputItemRepository items, DecisionInputValueRepository values,
			DecisionInputEventRepository events, DecisionInputConflictRepository conflicts, ExtractionRunRepository runs,
			AgentConversationRepository conversations, PlanningEntityRepository entities, CurrentUserService currentUser, Clock clock,
			PlatformTransactionManager transactionManager) {
		this.sheets = sheets;
		this.items = items;
		this.values = values;
		this.events = events;
		this.conflicts = conflicts;
		this.runs = runs;
		this.conversations = conversations;
		this.entities = entities;
		this.currentUser = currentUser;
		this.clock = clock;
		this.tx = new TransactionTemplate(transactionManager);
	}

	/* ====================================== reading ====================================== */

	/** The sheet of a conversation the caller owns, created on first use. */
	public UUID ensureSheetId(UUID conversationId) {
		UUID userId = currentUser.requireUserId();
		requireConversation(conversationId, userId);
		Optional<DecisionInput> existing = sheets.findByConversationIdAndOwnerUserId(conversationId, userId);
		if (existing.isPresent()) {
			return existing.get().getId();
		}
		try {
			return tx.execute(status -> {
				DecisionInput created = new DecisionInput();
				created.setOwnerUserId(userId);
				created.setConversationId(conversationId);
				return sheets.saveAndFlush(created).getId();
			});
		}
		catch (DataIntegrityViolationException raced) {
			return sheets.findByConversationIdAndOwnerUserId(conversationId, userId).orElseThrow().getId();
		}
	}

	public DomainConfiguration domainOf(UUID conversationId) {
		UUID userId = currentUser.requireUserId();
		AgentConversation c = requireConversation(conversationId, userId);
		return domainOf(c, userId);
	}

	private DomainConfiguration domainOf(AgentConversation c, UUID userId) {
		if (c.getEntityId() == null) {
			return DomainConfiguration.INDIVIDUAL;
		}
		return entities.findByIdAndOwnerUserId(c.getEntityId(), userId).map(e -> DomainConfiguration.valueOf(e.getEntityType()))
				.orElse(DomainConfiguration.INDIVIDUAL);
	}

	/** The sheet as it is right now, read in one consistent transaction. */
	public SheetData load(UUID conversationId) {
		UUID sheetId = ensureSheetId(conversationId);
		UUID userId = currentUser.requireUserId();
		return tx.execute(status -> read(sheetId, userId));
	}

	public SnapshotView snapshot(UUID conversationId) {
		UUID sheetId = ensureSheetId(conversationId);
		UUID userId = currentUser.requireUserId();
		AgentConversation conversation = requireConversation(conversationId, userId);
		DomainConfiguration domain = domainOf(conversation, userId);
		return tx.execute(status -> view(sheetId, userId, conversationId, domain));
	}

	/** A sheet by its own id (used to tell whether a stored analysis made from it is outdated). Empty when it no longer exists or is not the caller's. */
	public Optional<SheetData> loadSheet(UUID sheetId) {
		UUID userId = currentUser.requireUserId();
		if (sheets.findByIdAndOwnerUserId(sheetId, userId).isEmpty()) {
			return Optional.empty();
		}
		return Optional.ofNullable(tx.execute(status -> read(sheetId, userId)));
	}

	public long version(UUID conversationId) {
		UUID sheetId = ensureSheetId(conversationId);
		UUID userId = currentUser.requireUserId();
		return sheets.findByIdAndOwnerUserId(sheetId, userId).orElseThrow().getVersion();
	}

	public List<EventView> history(UUID conversationId) {
		UUID sheetId = ensureSheetId(conversationId);
		UUID userId = currentUser.requireUserId();
		return events.findByDecisionInputIdAndOwnerUserIdOrderByCreatedAtDesc(sheetId, userId, PageRequest.of(0, 100)).stream()
				.map(e -> new EventView(e.getId(), e.getItemLabel(), e.getFieldKey(), e.getAction(), e.getOldText(), e.getNewText(),
						e.getSource(), e.getSheetVersion(), e.getCreatedAt()))
				.toList();
	}

	private SheetData read(UUID sheetId, UUID userId) {
		DecisionInput sheet = sheets.findByIdAndOwnerUserId(sheetId, userId)
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "DECISION_INPUT_NOT_FOUND", "Decision input not found."));
		List<DecisionInputItem> itemRows = items.findByDecisionInputIdAndOwnerUserIdOrderByKindAscNameAsc(sheetId, userId);
		List<DecisionInputValue> valueRows = values.findByDecisionInputIdAndOwnerUserId(sheetId, userId);
		Map<String, Value> scalars = new LinkedHashMap<>();
		Map<UUID, Map<String, Value>> byItem = new LinkedHashMap<>();
		for (DecisionInputValue v : valueRows) {
			if (v.getItemId() == null) {
				scalars.put(v.getFieldKey(), toValue(v));
			}
			else {
				byItem.computeIfAbsent(v.getItemId(), k -> new LinkedHashMap<>()).put(v.getFieldKey(), toValue(v));
			}
		}
		List<SheetData.Item> itemData = new ArrayList<>();
		for (DecisionInputItem i : itemRows) {
			itemData.add(new SheetData.Item(i.getId(), i.getKind(), i.getName(), byItem.getOrDefault(i.getId(), Map.of())));
		}
		return new SheetData(new SheetData.Header(sheet.getId(), sheet.getConversationId(), sheet.getObjective(), sheet.getObjectiveSource(),
				sheet.getDecisionType(), sheet.getVersion(), sheet.getCurrencyCode()), scalars, itemData);
	}

	private SnapshotView view(UUID sheetId, UUID userId, UUID conversationId, DomainConfiguration domain) {
		SheetData data = read(sheetId, userId);
		DecisionInput sheet = sheets.findByIdAndOwnerUserId(sheetId, userId).orElseThrow();
		List<FieldView> fields = new ArrayList<>();
		for (Def def : DecisionFields.forScope(Scope.SHEET)) {
			fields.add(fieldView(def, data.scalar(def.key())));
		}
		List<ItemView> itemViews = new ArrayList<>();
		for (SheetData.Item item : data.items()) {
			Scope scope = Scope.valueOf(item.kind());
			List<FieldView> itemFields = new ArrayList<>();
			for (Def def : DecisionFields.forScope(scope)) {
				itemFields.add(fieldView(def, item.field(def.key())));
			}
			itemViews.add(new ItemView(item.id(), item.kind(), item.name(), itemFields));
		}
		List<ConflictView> conflictViews = conflicts.findByDecisionInputIdAndOwnerUserIdAndStatusOrderByCreatedAtAsc(sheetId, userId, "OPEN").stream()
				.map(c -> new ConflictView(c.getId(), c.getItemId(), c.getItemLabel(), c.getFieldKey(), labelOf(c), c.getCurrentText(),
						c.getProposedText(), c.getReason(), c.getCreatedAt()))
				.toList();
		List<ExtractionRun> all = runs.findByConversationIdAndOwnerUserIdOrderByCreatedAtAsc(conversationId, userId);
		int pending = 0;
		int failed = 0;
		int done = 0;
		List<RunView> problems = new ArrayList<>();
		for (ExtractionRun r : all) {
			switch (r.getStatus()) {
				case "PENDING" -> {
					pending++;
					problems.add(runView(r));
				}
				case "FAILED" -> {
					failed++;
					problems.add(runView(r));
				}
				default -> done++;
			}
		}
		DecisionModelAssembler.Assembled assembled = DecisionModelAssembler.assemble(data, domain, LocalDate.now(clock));
		var coverage = CoverageAssessor.assess(assembled.known().model(), assembled.known().knowledge());
		List<String> notes = new ArrayList<>(assembled.notes());
		// Analyze now is offered as soon as ONE thing is recorded (an objective, an item, or any field that is known, unknown
		// or not applicable). The engine then calculates only what that supports; everything else stays null.
		boolean anythingRecorded = (sheet.getObjective() != null && !sheet.getObjective().isBlank())
				|| !itemViews.isEmpty()
				|| fields.stream().anyMatch(f -> !"NOT_SUPPLIED".equals(f.state()))
				|| coverage.available() + coverage.partial() > 0
				|| !assembled.scenarios().isEmpty();
		return new SnapshotView(sheet.getId(), conversationId, sheet.getVersion(), sheet.getObjective(), sheet.getObjectiveSource(),
				sheet.getDecisionType(), DecisionFields.DECISION_TYPES.stream().sorted().toList(), fields, itemViews, conflictViews,
				new SyncView(pending, failed, done, problems), coverage, notes, anythingRecorded, sheet.getUpdatedAt(), sheet.getCurrencyCode(),
				readinessOf(sheet.getDecisionType(), fields, anythingRecorded));
	}

	/** The engine input contract of this decision checked against the recorded fields (see {@link EngineRequirements}). */
	static com.novaris.lifesimulator.dto.decision.DecisionInputDtos.AnalysisReadiness readinessOf(String decisionType, List<FieldView> fields,
			boolean anythingRecorded) {
		java.util.Map<String, String> states = new java.util.HashMap<>();
		fields.forEach(f -> states.put(f.key(), f.state()));
		return EngineRequirements.assess(decisionType, states::get, anythingRecorded);
	}

	private static RunView runView(ExtractionRun r) {
		return new RunView(r.getId(), r.getMessageId(), r.getStatus(), r.getAttempts(), r.getErrorCode(), r.getErrorMessage(), r.getChangesApplied(),
				r.getConflictsOpened(), r.getRejectedCount(), r.getUpdatedAt());
	}

	private String labelOf(DecisionInputConflict c) {
		return DecisionFields.all().stream().filter(d -> d.key().equals(c.getFieldKey())).map(Def::label).findFirst().orElse(c.getFieldKey());
	}

	private static FieldView fieldView(Def def, Value v) {
		List<String> allowed = def.allowed() == null ? null : def.allowed().stream().sorted().toList();
		if (v == null) {
			return new FieldView(def.key(), def.label(), def.unit().name(), def.type().name(), "NOT_SUPPLIED", null, null, null, null, null, null, null, null,
					allowed, def.help());
		}
		return new FieldView(def.key(), def.label(), def.unit().name(), def.type().name(), v.state(), v.number(), v.text(), v.date(), v.certainty(),
				v.source(), v.evidence(), v.updatedAt(), v.writtenVersion(), allowed, def.help());
	}

	private static Value toValue(DecisionInputValue v) {
		return new Value(v.getState(), v.getNumValue(), v.getTextValue(), v.getDateValue(), v.getCertainty(), v.getSource(), v.getSourceMessageId(),
				v.getEvidence(), v.getWrittenVersion(), v.getUpdatedAt());
	}

	/* ====================================== writing ====================================== */

	/**
	 * Applies what one user message said. {@code baseVersion} is the sheet version the extraction model was shown: a value
	 * written after it is never overwritten. The whole call is one transaction under the sheet's lock.
	 */
	public ApplyResult applyExtraction(UUID conversationId, UUID runId, UUID messageId, long baseVersion, String objective, String decisionType,
			boolean correction, List<ProposedChange> changes) {
		return applyExtraction(conversationId, runId, messageId, baseVersion, objective, decisionType, null, correction, changes);
	}

	/** As above, with the currency the user named in this message (an ISO 4217 code already checked against the user's words), or null. */
	public ApplyResult applyExtraction(UUID conversationId, UUID runId, UUID messageId, long baseVersion, String objective, String decisionType,
			String currencyCode, boolean correction, List<ProposedChange> changes) {
		UUID sheetId = ensureSheetId(conversationId);
		UUID userId = currentUser.requireUserId();
		DomainConfiguration domain = domainOf(conversationId);
		return tx.execute(status -> {
			DecisionInput sheet = lock(sheetId, userId);
			Writer w = new Writer(sheet, userId, domain, "CONVERSATION", messageId, runId, baseVersion, true);
			w.applyObjective(objective, correction);
			w.applyDecisionType(decisionType, correction);
			w.applyCurrency(currencyCode, correction);
			for (ProposedChange c : changes) {
				w.apply(c);
			}
			return w.finish();
		});
	}

	/** The user's own edits in the table. Refused with 409 when the sheet changed after the version the user was looking at. */
	public SnapshotView update(UUID conversationId, ManualUpdate request) {
		UUID sheetId = ensureSheetId(conversationId);
		UUID userId = currentUser.requireUserId();
		AgentConversation conversation = requireConversation(conversationId, userId);
		DomainConfiguration domain = domainOf(conversation, userId);
		tx.executeWithoutResult(status -> {
			DecisionInput sheet = lock(sheetId, userId);
			if (request.expectedVersion() == null || request.expectedVersion() != sheet.getVersion()) {
				throw new ApiException(HttpStatus.CONFLICT, "DECISION_INPUT_STALE",
						"The decision inputs changed after you opened them (now version " + sheet.getVersion() + "). Reload and edit again; nothing was overwritten.");
			}
			Writer w = new Writer(sheet, userId, domain, "MANUAL", null, null, sheet.getVersion(), false);
			if (Boolean.TRUE.equals(request.clearObjective())) {
				w.clearObjective();
			}
			else if (request.objective() != null) {
				w.applyObjective(request.objective(), true);
			}
			if (request.decisionType() != null && !request.decisionType().isBlank()) {
				w.applyDecisionType(request.decisionType(), true);
			}
			if (Boolean.TRUE.equals(request.clearCurrency())) {
				w.clearCurrency();
			}
			else if (request.currencyCode() != null && !request.currencyCode().isBlank()) {
				w.applyCurrency(request.currencyCode(), true);
			}
			if (request.removeItems() != null) {
				for (UUID id : request.removeItems()) {
					w.apply(new ProposedChange(Scope.SHEET, id, null, null, Action.REMOVE_ITEM, null, null, true, null));
				}
			}
			if (request.addItems() != null) {
				for (ItemAdd add : request.addItems()) {
					Scope scope = DecisionFields.scopeOfKind(add.kind()).orElse(null);
					if (scope == null) {
						w.reject(null, add.name(), "The kind \"" + add.kind() + "\" is not supported.");
						continue;
					}
					w.apply(new ProposedChange(scope, null, add.name(), null, Action.ADD_ITEM, null, null, true, null));
				}
			}
			if (request.edits() != null) {
				for (FieldEdit edit : request.edits()) {
					w.apply(toChange(edit));
				}
			}
			ApplyResult r = w.finish();
			if (!r.rejected().isEmpty() && r.applied() == 0) {
				throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DECISION_INPUT",
						r.rejected().stream().map(Rejection::reason).distinct().reduce((a, b) -> a + " " + b).orElse("Nothing could be saved."));
			}
		});
		return tx.execute(status -> view(sheetId, userId, conversationId, domain));
	}

	private ProposedChange toChange(FieldEdit edit) {
		String action = edit.action() == null ? "" : edit.action().trim().toUpperCase(Locale.ROOT);
		Action a;
		try {
			a = Action.valueOf(action);
		}
		catch (IllegalArgumentException e) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DECISION_INPUT", "The action \"" + edit.action() + "\" is not supported.");
		}
		if (a == Action.ADD_ITEM || a == Action.REMOVE_ITEM) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DECISION_INPUT", "Use addItems and removeItems to add or remove items.");
		}
		Scope scope = edit.itemId() == null ? Scope.SHEET : Scope.OBJECTIVE; // the real scope is taken from the stored item
		return new ProposedChange(scope, edit.itemId(), null, edit.field(), a, new FieldInput(edit.number(), edit.text(), edit.date()),
				edit.certainty() == null ? "CONFIRMED" : edit.certainty().trim().toUpperCase(Locale.ROOT), true, null);
	}

	public SnapshotView resolveConflict(UUID conversationId, UUID conflictId, ConflictResolution resolution) {
		UUID sheetId = ensureSheetId(conversationId);
		UUID userId = currentUser.requireUserId();
		AgentConversation conversation = requireConversation(conversationId, userId);
		DomainConfiguration domain = domainOf(conversation, userId);
		String choice = resolution.resolution() == null ? "" : resolution.resolution().trim().toUpperCase(Locale.ROOT);
		if (!choice.equals("KEEP") && !choice.equals("ACCEPT")) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_RESOLUTION", "Choose KEEP (the recorded value) or ACCEPT (the new statement).");
		}
		tx.executeWithoutResult(status -> {
			DecisionInput sheet = lock(sheetId, userId);
			if (resolution.expectedVersion() != null && resolution.expectedVersion() != sheet.getVersion()) {
				throw new ApiException(HttpStatus.CONFLICT, "DECISION_INPUT_STALE", "The decision inputs changed. Reload before resolving.");
			}
			DecisionInputConflict c = conflicts.findByIdAndOwnerUserId(conflictId, userId)
					.filter(x -> x.getDecisionInputId().equals(sheetId))
					.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "CONFLICT_NOT_FOUND", "That conflict was not found."));
			if (!"OPEN".equals(c.getStatus())) {
				throw new ApiException(HttpStatus.CONFLICT, "CONFLICT_RESOLVED", "That conflict was already resolved.");
			}
			Writer w = new Writer(sheet, userId, domain, "CONVERSATION", c.getSourceMessageId(), null, sheet.getVersion(), false);
			if (choice.equals("KEEP")) {
				w.closeConflict(c, "KEPT", "CONFLICT_KEPT");
				return;
			}
			// Accepting the new statement writes it like any other change; the writer then closes this conflict as ACCEPTED.
			w.closeAs("ACCEPTED", "CONFLICT_ACCEPTED");
			w.apply(decodeProposal(c));
			ApplyResult r = w.finish();
			if (r.applied() == 0 && !r.rejected().isEmpty()) {
				throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DECISION_INPUT", r.rejected().get(0).reason());
			}
			if ("OPEN".equals(c.getStatus())) {
				w.closeConflict(c, "ACCEPTED", "CONFLICT_ACCEPTED");
			}
		});
		return tx.execute(status -> view(sheetId, userId, conversationId, domain));
	}

	private ProposedChange decodeProposal(DecisionInputConflict c) {
		try {
			JsonNode n = JSON.readTree(c.getProposedJson());
			String state = n.path("state").asString("KNOWN");
			Scope scope = Scope.valueOf(n.path("scope").asString("SHEET"));
			Action action = switch (state) {
				case "UNKNOWN" -> Action.MARK_UNKNOWN;
				case "NOT_APPLICABLE" -> Action.MARK_NOT_APPLICABLE;
				default -> Action.SET;
			};
			FieldInput in = new FieldInput(n.has("number") && !n.get("number").isNull() ? n.get("number").decimalValue() : null,
					n.path("text").isNull() || !n.has("text") ? null : n.get("text").asString(),
					n.has("date") && !n.get("date").isNull() ? LocalDate.parse(n.get("date").asString()) : null);
			return new ProposedChange(scope, c.getItemId(), c.getItemLabel(), c.getFieldKey(), action, in, n.path("certainty").asString("CONFIRMED"), true,
					n.path("evidence").asString(null));
		}
		catch (RuntimeException e) {
			throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "An unexpected server error occurred.");
		}
	}

	private DecisionInput lock(UUID sheetId, UUID userId) {
		return sheets.findByIdAndOwnerUserIdForUpdate(sheetId, userId)
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "DECISION_INPUT_NOT_FOUND", "Decision input not found."));
	}

	private AgentConversation requireConversation(UUID conversationId, UUID userId) {
		return conversations.findByIdAndOwnerUserId(conversationId, userId)
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "CONVERSATION_NOT_FOUND", "Conversation not found."));
	}

	/* ====================================== the writer ====================================== */

	/** Applies changes to one locked sheet and keeps the counters, the history and the version. */
	private final class Writer {

		private final DecisionInput sheet;
		private final UUID userId;
		private final DomainConfiguration domain;
		private final String source;
		private final UUID messageId;
		private final UUID runId;
		private final long baseVersion;
		private final boolean fromExtraction;
		private final long newVersion;
		private boolean changed;
		/** How an open conflict on a field is closed when a value is written to that field. */
		private String closeStatus;
		private String closeEvent;
		private int applied;
		private int unchanged;
		private int conflictCount;
		private final List<Rejection> rejected = new ArrayList<>();
		private final List<String> summaries = new ArrayList<>();

		Writer(DecisionInput sheet, UUID userId, DomainConfiguration domain, String source, UUID messageId, UUID runId, long baseVersion,
				boolean fromExtraction) {
			this.sheet = sheet;
			this.userId = userId;
			this.domain = domain;
			this.source = source;
			this.messageId = messageId;
			this.runId = runId;
			this.baseVersion = baseVersion;
			this.fromExtraction = fromExtraction;
			this.newVersion = sheet.getVersion() + 1;
			// A later statement that settles a disagreement accepts it; a manual edit decides it too (the user chose the value).
			this.closeStatus = fromExtraction ? "ACCEPTED" : "KEPT";
			this.closeEvent = fromExtraction ? "CONFLICT_ACCEPTED" : "CONFLICT_KEPT";
		}

		void closeAs(String status, String eventAction) {
			this.closeStatus = status;
			this.closeEvent = eventAction;
		}

		void reject(String field, String itemName, String reason) {
			rejected.add(new Rejection(field, itemName, reason));
		}

		ApplyResult finish() {
			finishQuietly();
			return new ApplyResult(applied, unchanged, conflictCount, rejected, summaries, sheet.getVersion());
		}

		void finishQuietly() {
			if (changed) {
				sheet.setVersion(newVersion);
				sheets.saveAndFlush(sheet);
			}
		}

		/* ---- objective and type ---- */

		void applyObjective(String text, boolean correction) {
			if (text == null || text.isBlank()) {
				return;
			}
			String clean = text.replaceAll("\\p{Cntrl}", " ").replaceAll("\\s+", " ").trim();
			if (clean.length() > 2000) {
				reject("OBJECTIVE", null, "The decision objective is longer than 2000 characters.");
				return;
			}
			if (clean.equals(sheet.getObjective())) {
				unchanged++;
				return;
			}
			boolean protectedValue = fromExtraction && sheet.getObjective() != null && !correction
					&& "MANUAL".equals(sheet.getObjectiveSource()) && sheet.getObjectiveVersion() != null && sheet.getObjectiveVersion() > baseVersion;
			if (protectedValue) {
				reject("OBJECTIVE", null, "You edited the decision objective after this message was read, so it was not changed.");
				return;
			}
			String old = sheet.getObjective();
			sheet.setObjective(clean);
			sheet.setObjectiveSource(source);
			sheet.setObjectiveVersion(newVersion);
			event(null, null, "OBJECTIVE", "OBJECTIVE_SET", shorten(old), shorten(clean));
			applied++;
			changed = true;
			summaries.add("Decision objective set.");
		}

		void clearObjective() {
			if (sheet.getObjective() == null) {
				return;
			}
			String old = sheet.getObjective();
			sheet.setObjective(null);
			sheet.setObjectiveSource(null);
			sheet.setObjectiveVersion(newVersion);
			event(null, null, "OBJECTIVE", "CLEAR", shorten(old), null);
			applied++;
			changed = true;
		}

		void applyDecisionType(String type, boolean correction) {
			if (type == null || type.isBlank()) {
				return;
			}
			String up = type.trim().toUpperCase(Locale.ROOT);
			if (!DecisionFields.DECISION_TYPES.contains(up)) {
				reject("DECISION_TYPE", null, "The decision type \"" + type + "\" is not supported.");
				return;
			}
			if (up.equals(sheet.getDecisionType())) {
				unchanged++;
				return;
			}
			if (fromExtraction && sheet.getDecisionType() != null && !"GENERAL".equals(sheet.getDecisionType()) && !correction) {
				return; // the first understanding of the kind of decision stands unless the user changes it
			}
			String old = sheet.getDecisionType();
			sheet.setDecisionType(up);
			event(null, null, "DECISION_TYPE", "TYPE_SET", old, up);
			applied++;
			changed = true;
		}

		/** The currency of the sheet's money figures. A label only: amounts are never converted. */
		void applyCurrency(String code, boolean correction) {
			if (code == null || code.isBlank()) {
				return;
			}
			String up = code.trim().toUpperCase(Locale.ROOT);
			try {
				if (!up.matches("[A-Z]{3}")) {
					throw new IllegalArgumentException();
				}
				java.util.Currency.getInstance(up);
			}
			catch (IllegalArgumentException e) {
				reject("CURRENCY", null, "\"" + code + "\" is not an ISO 4217 currency code.");
				return;
			}
			if (up.equals(sheet.getCurrencyCode())) {
				unchanged++;
				return;
			}
			if (fromExtraction && sheet.getCurrencyCode() != null && !correction) {
				reject("CURRENCY", null, "The amounts are recorded in " + sheet.getCurrencyCode() + "; " + up
						+ " was mentioned but not applied. Amounts are never converted. Say so explicitly if the currency should change.");
				return;
			}
			String old = sheet.getCurrencyCode();
			sheet.setCurrencyCode(up);
			event(null, null, "CURRENCY", old == null ? "SET" : "CHANGE", old, up);
			applied++;
			changed = true;
			summaries.add("Currency recorded as " + up + ".");
		}

		void clearCurrency() {
			if (sheet.getCurrencyCode() == null) {
				return;
			}
			String old = sheet.getCurrencyCode();
			sheet.setCurrencyCode(null);
			event(null, null, "CURRENCY", "CLEAR", old, null);
			applied++;
			changed = true;
		}

		/* ---- fields and items ---- */

		void apply(ProposedChange c) {
			try {
				applyUnchecked(c);
			}
			catch (Rejected r) {
				reject(c.field(), c.itemName(), r.getMessage());
			}
		}

		private void applyUnchecked(ProposedChange c) {
			if (c.action() == Action.ADD_ITEM) {
				addItem(c.scope(), c.itemName());
				return;
			}
			if (c.action() == Action.REMOVE_ITEM) {
				removeItem(c);
				return;
			}
			Def def;
			UUID itemId = null;
			String itemLabel = null;
			Scope scope = c.scope();
			if (scope == Scope.SHEET && c.itemId() == null) {
				def = DecisionFields.find(Scope.SHEET, c.field()).orElseThrow(() -> new Rejected("The field \"" + c.field() + "\" is not part of a decision."));
			}
			else {
				DecisionInputItem item = resolveItem(c, c.action() == Action.SET);
				itemId = item.getId();
				itemLabel = item.getName();
				scope = Scope.valueOf(item.getKind());
				Scope itemScope = scope;
				def = DecisionFields.find(itemScope, c.field())
						.orElseThrow(() -> new Rejected("A " + itemScope.name().toLowerCase(Locale.ROOT) + " has no field \"" + c.field() + "\"."));
			}
			switch (c.action()) {
				case SET -> {
					FieldInput in = DecisionFields.validate(def, c.value(), domain);
					String certainty = c.certainty() == null ? "CONFIRMED" : c.certainty();
					if (!certainty.equals("CONFIRMED") && !certainty.equals("ESTIMATE") && !certainty.equals("ASSUMPTION")) {
						throw new Rejected("The certainty \"" + certainty + "\" is not supported.");
					}
					setValue(itemId, itemLabel, def, Value.KNOWN, in, certainty, c.evidence(), c.correction());
				}
				case MARK_UNKNOWN -> setValue(itemId, itemLabel, def, Value.UNKNOWN, null, null, c.evidence(), c.correction());
				case MARK_NOT_APPLICABLE -> setValue(itemId, itemLabel, def, Value.NOT_APPLICABLE, null, null, c.evidence(), c.correction());
				case CLEAR -> clearValue(itemId, itemLabel, def, c.correction());
				default -> throw new Rejected("That action is not supported for a field.");
			}
		}

		private DecisionInputItem resolveItem(ProposedChange c, boolean createIfMissing) {
			if (c.itemId() != null) {
				return items.findByIdAndDecisionInputIdAndOwnerUserId(c.itemId(), sheet.getId(), userId)
						.orElseThrow(() -> new Rejected("That item no longer exists."));
			}
			String name = cleanName(c.itemName());
			Optional<DecisionInputItem> found = items.findByDecisionInputIdAndKindAndNameIgnoreCase(sheet.getId(), c.scope().name(), name);
			if (found.isPresent()) {
				return found.get();
			}
			if (!createIfMissing) {
				throw new Rejected("There is no " + c.scope().name().toLowerCase(Locale.ROOT) + " named \"" + name + "\".");
			}
			return createItem(c.scope(), name);
		}

		private void addItem(Scope scope, String rawName) {
			if (scope == null || scope == Scope.SHEET) {
				throw new Rejected("An item needs a kind.");
			}
			String name = cleanName(rawName);
			if (items.findByDecisionInputIdAndKindAndNameIgnoreCase(sheet.getId(), scope.name(), name).isPresent()) {
				unchanged++;
				return;
			}
			createItem(scope, name);
		}

		private DecisionInputItem createItem(Scope scope, String name) {
			long total = items.countByDecisionInputId(sheet.getId());
			if (total >= MAX_ITEMS) {
				throw new Rejected("A decision can hold at most " + MAX_ITEMS + " items.");
			}
			DecisionInputItem item = new DecisionInputItem();
			item.setDecisionInputId(sheet.getId());
			item.setOwnerUserId(userId);
			item.setKind(scope.name());
			item.setName(name);
			item.setCreatedVersion(newVersion);
			DecisionInputItem saved = items.saveAndFlush(item);
			event(saved.getId(), name, null, "ITEM_ADDED", null, scope.name().toLowerCase(Locale.ROOT));
			applied++;
			changed = true;
			summaries.add("Added " + scope.name().toLowerCase(Locale.ROOT) + " \"" + name + "\".");
			return saved;
		}

		private void removeItem(ProposedChange c) {
			if (fromExtraction && !c.correction()) {
				throw new Rejected("Removing something needs an explicit statement that it no longer applies.");
			}
			DecisionInputItem item = c.itemId() != null
					? items.findByIdAndDecisionInputIdAndOwnerUserId(c.itemId(), sheet.getId(), userId).orElse(null)
					: items.findByDecisionInputIdAndKindAndNameIgnoreCase(sheet.getId(), c.scope().name(), cleanName(c.itemName())).orElse(null);
			if (item == null) {
				unchanged++;
				return;
			}
			values.deleteByItemId(item.getId());
			items.delete(item);
			items.flush();
			event(item.getId(), item.getName(), null, "ITEM_REMOVED", item.getKind().toLowerCase(Locale.ROOT), null);
			applied++;
			changed = true;
			summaries.add("Removed " + item.getKind().toLowerCase(Locale.ROOT) + " \"" + item.getName() + "\".");
		}

		private void setValue(UUID itemId, String itemLabel, Def def, String state, FieldInput in, String certainty, String evidence, boolean correction) {
			DecisionInputValue existing = findValue(itemId, def.key());
			Value oldV = existing == null ? null : toValue(existing);
			Value newV = new Value(state, in == null ? null : in.number(), in == null ? null : in.text(), in == null ? null : in.date(),
					Value.KNOWN.equals(state) ? certainty : null, source, messageId, shorten(evidence), newVersion, Instant.now(clock));
			if (oldV != null && oldV.sameAs(newV)) {
				unchanged++;
				resolveOpen(itemId, def.key(), "KEPT", "CONFLICT_KEPT");
				return;
			}
			if (oldV != null && fromExtraction) {
				if (existing.getWrittenVersion() > baseVersion) {
					openConflict(itemId, itemLabel, def, oldV, newV, "This was changed after your message was read, so the new statement was not applied.");
					return;
				}
				if (oldV.known() && !correction) {
					openConflict(itemId, itemLabel, def, oldV, newV, "You said something different before. Tell me which one is right.");
					return;
				}
			}
			DecisionInputValue row = existing == null ? new DecisionInputValue() : existing;
			if (existing == null) {
				row.setDecisionInputId(sheet.getId());
				row.setOwnerUserId(userId);
				row.setItemId(itemId);
				row.setFieldKey(def.key());
			}
			row.setState(state);
			row.setNumValue(in == null ? null : in.number());
			row.setTextValue(in == null ? null : in.text());
			row.setDateValue(in == null ? null : in.date());
			row.setCertainty(Value.KNOWN.equals(state) ? certainty : null);
			row.setSource(source);
			row.setSourceMessageId(messageId);
			row.setEvidence(shorten(evidence));
			row.setWrittenVersion(newVersion);
			row.setUpdatedAt(Instant.now(clock));
			values.saveAndFlush(row);
			String action = Value.UNKNOWN.equals(state) ? "MARK_UNKNOWN" : Value.NOT_APPLICABLE.equals(state) ? "MARK_NOT_APPLICABLE"
					: oldV == null || !oldV.known() ? "SET" : "CHANGE";
			event(itemId, itemLabel, def.key(), action, oldV == null ? null : oldV.display(), newV.display());
			resolveOpen(itemId, def.key(), closeStatus, closeEvent);
			applied++;
			changed = true;
			summaries.add((itemLabel == null ? "" : itemLabel + ": ") + def.label() + " = " + newV.display() + ".");
		}

		private void clearValue(UUID itemId, String itemLabel, Def def, boolean correction) {
			DecisionInputValue existing = findValue(itemId, def.key());
			if (existing == null) {
				unchanged++;
				return;
			}
			if (fromExtraction) {
				if (existing.getWrittenVersion() > baseVersion) {
					openConflict(itemId, itemLabel, def, toValue(existing), new Value(Value.UNKNOWN, null, null, null, null, source, messageId, null, newVersion,
							Instant.now(clock)), "This was changed after your message was read, so it was not cleared.");
					return;
				}
				if (!correction) {
					throw new Rejected("Clearing a value needs an explicit statement that it no longer applies.");
				}
			}
			Value old = toValue(existing);
			values.delete(existing);
			values.flush();
			event(itemId, itemLabel, def.key(), "CLEAR", old.display(), null);
			applied++;
			changed = true;
			summaries.add((itemLabel == null ? "" : itemLabel + ": ") + def.label() + " cleared.");
		}

		private DecisionInputValue findValue(UUID itemId, String key) {
			return (itemId == null ? values.findByDecisionInputIdAndItemIdIsNullAndFieldKey(sheet.getId(), key)
					: values.findByDecisionInputIdAndItemIdAndFieldKey(sheet.getId(), itemId, key)).orElse(null);
		}

		/* ---- conflicts ---- */

		private void openConflict(UUID itemId, String itemLabel, Def def, Value current, Value proposed, String reason) {
			resolveOpen(itemId, def.key(), "KEPT", null); // a newer statement replaces an older unresolved one
			ObjectNode json = JSON.createObjectNode();
			json.put("scope", def.scope().name());
			json.put("state", proposed.state());
			json.put("number", proposed.number());
			json.put("text", proposed.text());
			json.put("date", proposed.date() == null ? null : proposed.date().toString());
			json.put("certainty", proposed.certainty());
			json.put("evidence", proposed.evidence());
			DecisionInputConflict c = new DecisionInputConflict();
			c.setDecisionInputId(sheet.getId());
			c.setOwnerUserId(userId);
			c.setItemId(itemId);
			c.setItemLabel(itemLabel);
			c.setFieldKey(def.key());
			c.setCurrentText(shorten(current.display()));
			c.setProposedJson(json.toString());
			c.setProposedText(shorten(proposed.display()));
			c.setReason(reason);
			c.setSourceMessageId(messageId);
			c.setExtractionRunId(runId);
			conflicts.saveAndFlush(c);
			event(itemId, itemLabel, def.key(), "CONFLICT_OPENED", current.display(), proposed.display());
			conflictCount++;
		}

		private void resolveOpen(UUID itemId, String key, String status, String eventAction) {
			Optional<DecisionInputConflict> open = itemId == null
					? conflicts.findFirstByDecisionInputIdAndFieldKeyAndItemIdIsNullAndStatus(sheet.getId(), key, "OPEN")
					: conflicts.findFirstByDecisionInputIdAndFieldKeyAndItemIdAndStatus(sheet.getId(), key, itemId, "OPEN");
			open.ifPresent(c -> closeConflict(c, status, eventAction));
		}

		void closeConflict(DecisionInputConflict c, String status, String eventAction) {
			c.setStatus(status);
			c.setResolvedAt(Instant.now(clock));
			conflicts.saveAndFlush(c);
			if (eventAction != null) {
				event(c.getItemId(), c.getItemLabel(), c.getFieldKey(), eventAction, c.getCurrentText(), c.getProposedText());
			}
		}

		/* ---- history ---- */

		private void event(UUID itemId, String itemLabel, String field, String action, String oldText, String newText) {
			DecisionInputEvent e = new DecisionInputEvent();
			e.setDecisionInputId(sheet.getId());
			e.setOwnerUserId(userId);
			e.setItemId(itemId);
			e.setItemLabel(itemLabel);
			e.setFieldKey(field);
			e.setAction(action);
			e.setOldText(shorten(oldText));
			e.setNewText(shorten(newText));
			e.setSource(source);
			e.setSourceMessageId(messageId);
			e.setExtractionRunId(runId);
			// A conflict does not change the sheet, so its history entry carries the current version; every other entry the new one.
			e.setSheetVersion(action.startsWith("CONFLICT") ? sheet.getVersion() : newVersion);
			events.save(e);
		}
	}

	private static String cleanName(String raw) {
		String name = raw == null ? "" : raw.replaceAll("\\p{Cntrl}", " ").replaceAll("\\s+", " ").trim();
		if (name.isEmpty()) {
			throw new Rejected("An item needs a name.");
		}
		if (name.length() > 100) {
			throw new Rejected("A name is longer than 100 characters.");
		}
		return name;
	}

	private static String shorten(String text) {
		if (text == null) {
			return null;
		}
		String t = text.replaceAll("\\p{Cntrl}", " ").replaceAll("\\s+", " ").trim();
		return t.length() > 480 ? t.substring(0, 477) + "..." : t;
	}
}
