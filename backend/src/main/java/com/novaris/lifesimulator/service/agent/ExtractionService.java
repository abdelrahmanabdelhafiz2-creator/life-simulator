package com.novaris.lifesimulator.service.agent;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.novaris.lifesimulator.dto.agent.AgentDtos.ExtractionView;
import com.novaris.lifesimulator.dto.agent.AgentDtos.ProviderUsage;
import com.novaris.lifesimulator.dto.decision.DecisionInputDtos.SnapshotView;
import com.novaris.lifesimulator.entity.AgentMessage;
import com.novaris.lifesimulator.entity.ExtractionRun;
import com.novaris.lifesimulator.exception.ApiException;
import com.novaris.lifesimulator.repository.ExtractionRunRepository;
import com.novaris.lifesimulator.security.CurrentUserService;
import com.novaris.lifesimulator.service.agent.AgentJson.AgentOutputException;
import com.novaris.lifesimulator.service.agent.ExtractionParser.ParsedExtraction;
import com.novaris.lifesimulator.service.agent.ExtractionParser.RawChange;
import com.novaris.lifesimulator.service.ai.AiGateway;
import com.novaris.lifesimulator.service.ai.LlmClient.LlmMessage;
import com.novaris.lifesimulator.service.ai.LlmClient.LlmRequest;
import com.novaris.lifesimulator.service.ai.LlmErrors;
import com.novaris.lifesimulator.service.ai.LlmException;
import com.novaris.lifesimulator.service.decision.ApplyResult;
import com.novaris.lifesimulator.service.decision.DecisionFields;
import com.novaris.lifesimulator.service.decision.DecisionFields.Def;
import com.novaris.lifesimulator.service.decision.DecisionFields.FieldInput;
import com.novaris.lifesimulator.service.decision.DecisionFields.Rejected;
import com.novaris.lifesimulator.service.decision.DecisionFields.Scope;
import com.novaris.lifesimulator.service.decision.DecisionInputService;
import com.novaris.lifesimulator.service.decision.ProposedChange;
import com.novaris.lifesimulator.service.decision.ProposedChange.Action;
import com.novaris.lifesimulator.service.simulation.DomainConfiguration;

import tools.jackson.databind.JsonNode;

/**
 * The second of the two AI tasks run for every user message: read the latest message and update the structured decision
 * input. It is independent of the chat reply: it has its own run record (one per message, unique, so a retry is
 * idempotent), its own failure state and its own provider call. It never writes anything the user did not say:
 * <ul>
 * <li>every number must appear in the user's own words (digits, number words, "2k"); a model that returns a value the user
 * never stated has that value refused, not saved;</li>
 * <li>a date needs a year or a month in the user's words;</li>
 * <li>a model may only label a value CONFIRMED or ESTIMATE, never ASSUMPTION;</li>
 * <li>a statement that disagrees with the record is applied only when it is an explicit correction, otherwise it waits as a
 * conflict; a value written after the model saw the record is never overwritten.</li>
 * </ul>
 * If the model or the provider fails, the record stays exactly as it was, the run is marked FAILED and can be retried.
 */
@Service
public class ExtractionService {

	private static final Logger log = LoggerFactory.getLogger(ExtractionService.class);
	public static final int HISTORY_MESSAGES = 12;
	private static final Set<String> DONE = Set.of("APPLIED", "NO_CHANGE");
	/** An explicit zero needs one of these words (English, or Arabic: "صفر", "معنديش مصاريف", "مفيش", ...). */
	private static final Pattern ZERO_WORDS = Pattern.compile(
			"\\b(no|none|nothing|zero|nil|without|free|0)\\b|(?<![\\p{L}])(صفر|زيرو|مفيش|مافيش|معنديش|ماعنديش|لا يوجد|بدون)(?![\\p{L}])",
			Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
	/** A date needs a year, a month name (English or Arabic) or a d/m pattern in the user's own words. "Per month" is not a date. */
	private static final Pattern DATE_HINT = Pattern.compile(
			"(19|20|21)\\d{2}|jan(uary)?|feb(ruary)?|mar(ch)?|apr(il)?|may|jun(e)?|jul(y)?|aug(ust)?|sep(t(ember)?)?|oct(ober)?|nov(ember)?|dec(ember)?|\\d{1,2}[/.-]\\d{1,2}"
					+ "|يناير|فبراير|مارس|ابريل|أبريل|إبريل|مايو|يونيو|يوليو|اغسطس|أغسطس|سبتمبر|اكتوبر|أكتوبر|نوفمبر|ديسمبر",
			Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

	/** What one extraction did, and who did it. */
	public record Outcome(ExtractionView view, ProviderUsage usage, List<String> notes) {
	}

	private final AiGateway gateway;
	private final MasterPromptManager prompts;
	private final DecisionInputService sheets;
	private final ConversationService conversations;
	private final ExtractionParser parser;
	private final ExtractionRunRepository runs;
	private final CurrentUserService currentUser;
	private final Clock clock;
	private final TransactionTemplate tx;

	public ExtractionService(AiGateway gateway, MasterPromptManager prompts, DecisionInputService sheets, ConversationService conversations,
			ExtractionParser parser, ExtractionRunRepository runs, CurrentUserService currentUser, Clock clock, PlatformTransactionManager tm) {
		this.gateway = gateway;
		this.prompts = prompts;
		this.sheets = sheets;
		this.conversations = conversations;
		this.parser = parser;
		this.runs = runs;
		this.currentUser = currentUser;
		this.clock = clock;
		this.tx = new TransactionTemplate(tm);
	}

	/** Records that a message is waiting to be understood. Calling it again for the same message returns the same run. */
	public ExtractionRun begin(UUID conversationId, UUID messageId) {
		UUID userId = currentUser.requireUserId();
		long base = sheets.version(conversationId);
		return tx.execute(status -> runs.findByMessageIdAndOwnerUserId(messageId, userId).orElseGet(() -> {
			ExtractionRun r = new ExtractionRun();
			r.setOwnerUserId(userId);
			r.setConversationId(conversationId);
			r.setMessageId(messageId);
			r.setBaseVersion(base);
			r.setPromptVersion(prompts.version());
			return runs.saveAndFlush(r);
		}));
	}

	/**
	 * Runs (or re-runs) the extraction of one message. Safe to call repeatedly: a run that already took effect is returned as
	 * it is. A failure is reported in the returned outcome, never thrown, so the conversation can carry on.
	 */
	public Outcome run(UUID conversationId, UUID messageId) {
		UUID userId = currentUser.requireUserId();
		begin(conversationId, messageId);
		record Claim(ExtractionRun run, boolean alreadyDone) {
		}
		Claim claim = tx.execute(status -> {
			ExtractionRun r = runs.findByMessageIdAndOwnerUserId(messageId, userId).orElseThrow();
			ExtractionRun locked = runs.findByIdAndOwnerUserIdForUpdate(r.getId(), userId).orElseThrow();
			if (DONE.contains(locked.getStatus())) {
				return new Claim(locked, true);
			}
			locked.setAttempts(locked.getAttempts() + 1);
			locked.setStatus("PENDING");
			locked.setErrorCode(null);
			locked.setErrorMessage(null);
			return new Claim(runs.saveAndFlush(locked), false);
		});
		if (claim.alreadyDone()) {
			return outcomeOf(claim.run(), null);
		}
		ExtractionRun run = claim.run();
		DomainConfiguration domain = sheets.domainOf(conversationId);
		SnapshotView snapshot = sheets.snapshot(conversationId);
		List<AgentMessage> window = conversations.upTo(conversationId, messageId, HISTORY_MESSAGES);
		List<LlmMessage> messages = new ArrayList<>();
		List<String> userTexts = new ArrayList<>();
		for (AgentMessage m : window) {
			messages.add("USER".equals(m.getRole()) ? LlmMessage.user(m.getContent()) : LlmMessage.assistant(m.getContent()));
			if ("USER".equals(m.getRole())) {
				userTexts.add(m.getContent());
			}
		}
		String context = AgentJson.write(DecisionPromptContext.extractionContext(snapshot, domain, LocalDate.now(clock)));
		String system = prompts.systemPrompt(MasterPromptManager.Task.EXTRACTION, domain, context);

		AiGateway.Result result;
		ParsedExtraction parsed;
		try {
			AiGateway.Result first = gateway.generate(userId, new LlmRequest(system, messages, true, new BigDecimal("0.1"), null));
			result = first;
			try {
				parsed = parser.parse(first.response().text());
			}
			catch (AgentOutputException bad) {
				log.info("extraction_output_repair reason={}", bad.getMessage());
				List<LlmMessage> retry = new ArrayList<>(messages);
				String previous = first.response().text();
				retry.add(LlmMessage.assistant(previous.length() > 1500 ? previous.substring(0, 1500) : previous));
				retry.add(LlmMessage.user("That answer was not usable: " + bad.getMessage() + " Answer again with only the JSON object described in the task."));
				result = gateway.generate(userId, new LlmRequest(system, retry, true, new BigDecimal("0.1"), null));
				parsed = parser.parse(result.response().text());
			}
		}
		catch (LlmException e) {
			return fail(run, LlmErrors.toApi(e).getCode(), e.getMessage(), null);
		}
		catch (AgentOutputException e) {
			return fail(run, "EXTRACTION_INVALID_OUTPUT", "The AI answered in a form Life Simulator cannot use, so nothing from this message was saved. " + e.getMessage(), null);
		}
		ProviderUsage usage = ResultInterpreter.usage(result);
		return applyParsed(conversationId, messageId, parsed, usage, result.providerLabel(), userTexts);
	}

	/** The user messages up to and including {@code messageId} in the window the model saw: what numbers may be grounded in. */
	public List<String> userTextsUpTo(UUID conversationId, UUID messageId) {
		List<String> out = new ArrayList<>();
		for (AgentMessage m : conversations.upTo(conversationId, messageId, HISTORY_MESSAGES)) {
			if ("USER".equals(m.getRole())) {
				out.add(m.getContent());
			}
		}
		return out;
	}

	/** Marks the extraction of a message FAILED (nothing was applied). A run that already took effect is left as it is. */
	public Outcome markFailed(UUID conversationId, UUID messageId, String code, String message) {
		ExtractionRun run = begin(conversationId, messageId);
		return fail(run, code, message, null);
	}

	/**
	 * Validates a parsed extraction against the catalogue and the user's own words and applies what passes, exactly once.
	 * Joins the caller's transaction when there is one (the coordinated turn applies the changes and stores the reply in one
	 * transaction); a run that already took effect is returned unchanged, so a repeated delivery applies nothing twice.
	 */
	public Outcome applyParsed(UUID conversationId, UUID messageId, ParsedExtraction parsed, ProviderUsage usage, String label, List<String> userTexts) {
		UUID userId = currentUser.requireUserId();
		ExtractionRun run = begin(conversationId, messageId);
		DomainConfiguration domain = sheets.domainOf(conversationId);
		List<String> rejected = new ArrayList<>();
		List<ProposedChange> changes = convert(parsed, userTexts, domain, rejected);
		String currency = groundedCurrency(parsed.currency(), userTexts.isEmpty() ? "" : userTexts.get(userTexts.size() - 1), rejected);
		boolean correction = parsed.changes().stream().anyMatch(RawChange::correction);
		ParsedExtraction finalParsed = parsed;
		Outcome outcome = tx.execute(status -> {
			ExtractionRun locked = runs.findByIdAndOwnerUserIdForUpdate(run.getId(), userId).orElseThrow();
			if (DONE.contains(locked.getStatus())) {
				return outcomeOf(locked, usage);
			}
			if (locked.getAttempts() == 0) {
				locked.setAttempts(1);
			}
			ApplyResult ar = sheets.applyExtraction(conversationId, locked.getId(), messageId, locked.getBaseVersion(), finalParsed.objective(),
					finalParsed.decisionType(), currency, correction, changes);
			List<String> allRejected = new ArrayList<>(rejected);
			ar.rejected().forEach(r -> allRejected.add((r.itemName() == null ? "" : r.itemName() + ": ") + (r.field() == null ? "" : labelOf(r.field()) + ": ") + r.reason()));
			List<String> notes = new ArrayList<>(finalParsed.ambiguities());
			notes.addAll(finalParsed.openQuestions());
			if (ar.conflicts() > 0) {
				notes.add(ar.conflicts() + " statement(s) disagree with what is recorded and wait for you to decide.");
			}
			locked.setStatus(ar.applied() > 0 || ar.conflicts() > 0 ? "APPLIED" : "NO_CHANGE");
			locked.setChangesApplied(ar.applied());
			locked.setConflictsOpened(ar.conflicts());
			locked.setRejectedCount(allRejected.size());
			locked.setProviderLabel(label);
			locked.setResultJson(AgentJson.write(Map.of("summaries", ar.summaries(), "rejected", allRejected, "notes", notes)));
			locked.setAppliedAt(java.time.Instant.now(clock));
			locked.setErrorCode(null);
			locked.setErrorMessage(null);
			return outcomeOf(runs.saveAndFlush(locked), usage);
		});
		return outcome;
	}

	/** Retries every message whose extraction is pending or failed, oldest first. */
	public List<Outcome> retryUnsynchronised(UUID conversationId) {
		return retryUnsynchronised(conversationId, Integer.MAX_VALUE);
	}

	/** As above, at most {@code limit} messages (each retry is a provider request, so Analyze now bounds how many it waits for). */
	public List<Outcome> retryUnsynchronised(UUID conversationId, int limit) {
		UUID userId = currentUser.requireUserId();
		conversations.requireOwned(conversationId);
		List<Outcome> out = new ArrayList<>();
		for (ExtractionRun r : runs.findByConversationIdAndOwnerUserIdAndStatusInOrderByCreatedAtAsc(conversationId, userId, List.of("PENDING", "FAILED"))) {
			if (out.size() >= limit) {
				break;
			}
			out.add(run(conversationId, r.getMessageId()));
		}
		return out;
	}

	public Outcome retry(UUID conversationId, UUID messageId) {
		UUID userId = currentUser.requireUserId();
		conversations.requireOwned(conversationId);
		runs.findByMessageIdAndOwnerUserId(messageId, userId).filter(r -> r.getConversationId().equals(conversationId))
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "EXTRACTION_NOT_FOUND", "There is nothing to retry for that message."));
		return run(conversationId, messageId);
	}

	/** The extraction state of every message of a conversation, by message id. */
	public Map<UUID, ExtractionView> viewsFor(UUID conversationId) {
		UUID userId = currentUser.requireUserId();
		Map<UUID, ExtractionView> out = new LinkedHashMap<>();
		for (ExtractionRun r : runs.findByConversationIdAndOwnerUserIdOrderByCreatedAtAsc(conversationId, userId)) {
			out.put(r.getMessageId(), outcomeOf(r, null).view());
		}
		return out;
	}

	/* ---------- helpers ---------- */

	private Outcome fail(ExtractionRun run, String code, String message, ProviderUsage usage) {
		UUID userId = currentUser.requireUserId();
		return tx.execute(status -> {
			ExtractionRun locked = runs.findByIdAndOwnerUserIdForUpdate(run.getId(), userId).orElseThrow();
			if (!DONE.contains(locked.getStatus())) {
				locked.setStatus("FAILED");
				locked.setErrorCode(code);
				locked.setErrorMessage(message.length() > 480 ? message.substring(0, 480) : message);
				runs.saveAndFlush(locked);
			}
			return outcomeOf(locked, usage);
		});
	}

	private Outcome outcomeOf(ExtractionRun r, ProviderUsage usage) {
		ExtractionView view = ExtractionViews.of(r);
		return new Outcome(view, usage == null ? ProviderUsage.none(r.getProviderLabel() == null ? "No AI request was made for this view." : "Answered by " + r.getProviderLabel() + ".") : usage, view.notes());
	}

	private static String labelOf(String field) {
		return DecisionFields.all().stream().filter(d -> d.key().equals(field)).map(Def::label).findFirst().orElse(field);
	}

	/**
	 * Checks every raw change against the catalogue and the user's own words and turns the acceptable ones into
	 * {@link ProposedChange}s. A change that is refused is listed with the reason; nothing is silently dropped.
	 */
	List<ProposedChange> convert(ParsedExtraction parsed, List<String> userTexts, DomainConfiguration domain, List<String> rejected) {
		Set<BigDecimal> numbers = new HashSet<>();
		StringBuilder all = new StringBuilder();
		for (String t : userTexts) {
			numbers.addAll(NumberText.numbers(t, true));
			all.append(t).append('\n');
		}
		String allText = all.toString();
		List<ProposedChange> out = new ArrayList<>();
		for (RawChange raw : parsed.changes()) {
			String where = (raw.item() == null ? "" : raw.item() + ": ") + (raw.field() == null ? raw.action() : labelOf(raw.field().toUpperCase(Locale.ROOT)));
			try {
				out.add(convertOne(raw, numbers, allText, domain));
			}
			catch (Rejected r) {
				rejected.add(where + ": " + r.getMessage());
			}
		}
		for (String problem : parsed.problems()) {
			log.debug("extraction_parse_note {}", problem);
		}
		return out;
	}

	private ProposedChange convertOne(RawChange raw, Set<BigDecimal> numbers, String allText, DomainConfiguration domain) {
		String scopeName = raw.scope().trim().toUpperCase(Locale.ROOT);
		Scope scope;
		try {
			scope = Scope.valueOf(scopeName);
		}
		catch (IllegalArgumentException e) {
			throw new Rejected("The scope \"" + raw.scope() + "\" is not supported.");
		}
		Action action;
		try {
			action = Action.valueOf(raw.action().trim().toUpperCase(Locale.ROOT));
		}
		catch (IllegalArgumentException e) {
			throw new Rejected("The action \"" + raw.action() + "\" is not supported.");
		}
		String certainty = raw.certainty() == null ? "CONFIRMED" : raw.certainty().trim().toUpperCase(Locale.ROOT);
		if (!certainty.equals("CONFIRMED") && !certainty.equals("ESTIMATE")) {
			throw new Rejected("Only a value you stated or estimated is saved; a guess by the assistant is not.");
		}
		boolean itemScope = scope != Scope.SHEET;
		if (itemScope && (raw.item() == null || raw.item().isBlank())) {
			throw new Rejected("An item needs a name.");
		}
		if (action == Action.ADD_ITEM || action == Action.REMOVE_ITEM) {
			if (!itemScope) {
				throw new Rejected("Only an item can be added or removed.");
			}
			return new ProposedChange(scope, null, raw.item(), null, action, null, certainty, raw.correction(), raw.evidence());
		}
		if (raw.field() == null) {
			throw new Rejected("A change needs a field.");
		}
		Def def = DecisionFields.find(scope, raw.field())
				.orElseThrow(() -> new Rejected("The field \"" + raw.field() + "\" is not part of a " + scope.name().toLowerCase(Locale.ROOT) + "."));
		FieldInput input = null;
		if (action == Action.SET) {
			input = valueOf(def, raw, numbers, allText, domain);
		}
		return new ProposedChange(scope, null, itemScope ? raw.item() : null, def.key(), action, input, certainty, raw.correction(), raw.evidence());
	}

	private FieldInput valueOf(Def def, RawChange raw, Set<BigDecimal> numbers, String allText, DomainConfiguration domain) {
		JsonNode v = raw.value();
		if (v == null || v.isNull()) {
			throw new Rejected("No value was given.");
		}
		switch (def.type()) {
			case NUMBER: {
				BigDecimal stated = toDecimal(v);
				if (!groundedNumber(stated, def, numbers, allText)) {
					throw new Rejected(stated.stripTrailingZeros().toPlainString() + " does not appear in what you wrote, so it was not saved. If you meant it, tell me the figure.");
				}
				// Strict period guard: a recurring amount is never assumed to be monthly. Without MONTH, WEEK or YEAR it is not
				// saved, and the reply asks for the period. An explicit zero has no period to state.
				if (def.isMoneyPerMonth() && stated.signum() != 0 && (raw.period() == null || raw.period().isBlank())) {
					throw new Rejected("No time period (monthly, weekly or yearly) was stated for " + stated.stripTrailingZeros().toPlainString()
							+ ", so it was not saved yet. Say whether it is per month, per week or per year.");
				}
				BigDecimal value = def.isMoneyPerMonth() ? DecisionFields.toMonthly(stated, raw.period()) : stated;
				return new FieldInput(value, null, null);
			}
			case DATE: {
				LocalDate date;
				try {
					date = LocalDate.parse(v.asString().trim());
				}
				catch (RuntimeException e) {
					throw new Rejected("The date must be written YYYY-MM-DD.");
				}
				if (!DATE_HINT.matcher(NumberText.normalizeDigits(allText)).find()) {
					throw new Rejected("You did not state a date (a day, month or year), so " + date + " was not saved.");
				}
				return new FieldInput(null, null, date);
			}
			default:
				if (!v.isString()) {
					throw new Rejected("A text value was expected.");
				}
				return new FieldInput(null, v.asString(), null);
		}
	}

	private static BigDecimal toDecimal(JsonNode v) {
		try {
			if (v.isNumber()) {
				return v.decimalValue();
			}
			if (v.isString()) {
				String s = NumberText.normalizeDigits(v.asString()).trim().replaceAll("[\\s,$€£]", "");
				if (!s.isEmpty()) {
					return new BigDecimal(s);
				}
			}
		}
		catch (NumberFormatException e) {
			// falls through to the refusal below
		}
		throw new Rejected("A number was expected.");
	}

	/** Words and symbols by which a user names a currency, per ISO code. A code is also recognised by itself ("20,000 EGP"). */
	private static final Map<String, Pattern> CURRENCY_WORDS = Map.ofEntries(
			Map.entry("USD", Pattern.compile("\\$|\\bdollars?\\b|\\busd\\b|دولار", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)),
			Map.entry("EUR", Pattern.compile("€|\\beuros?\\b|يورو", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)),
			Map.entry("GBP", Pattern.compile("£|\\bpounds? sterling\\b|\\bquid\\b", Pattern.CASE_INSENSITIVE)),
			Map.entry("EGP", Pattern.compile("\\begyptian pounds?\\b|ج\\.?م|جنيه", Pattern.CASE_INSENSITIVE)),
			Map.entry("SAR", Pattern.compile("\\bsaudi riyals?\\b|\\briyals?\\b|ريال", Pattern.CASE_INSENSITIVE)),
			Map.entry("AED", Pattern.compile("\\bdirhams?\\b|درهم", Pattern.CASE_INSENSITIVE)),
			Map.entry("INR", Pattern.compile("₹|\\brupees?\\b", Pattern.CASE_INSENSITIVE)),
			Map.entry("JPY", Pattern.compile("¥|\\byen\\b", Pattern.CASE_INSENSITIVE)));

	/**
	 * The currency the model reported, kept only when it is a real ISO 4217 code that the user's latest message names
	 * (the code itself, a symbol or a currency word). Otherwise nothing is recorded: a currency is never guessed.
	 */
	static String groundedCurrency(String reported, String latestUserText, List<String> rejected) {
		if (reported == null || reported.isBlank()) {
			return null;
		}
		String code = reported.trim().toUpperCase(Locale.ROOT);
		try {
			if (!code.matches("[A-Z]{3}")) {
				throw new IllegalArgumentException();
			}
			java.util.Currency.getInstance(code);
		}
		catch (IllegalArgumentException e) {
			rejected.add("Currency: \"" + reported + "\" is not a currency code, so no currency was recorded.");
			return null;
		}
		String text = latestUserText == null ? "" : latestUserText;
		boolean named = Pattern.compile("\\b" + code + "\\b", Pattern.CASE_INSENSITIVE).matcher(text).find()
				|| (CURRENCY_WORDS.containsKey(code) && CURRENCY_WORDS.get(code).matcher(text).find());
		if (!named) {
			rejected.add("Currency: " + code + " does not appear in what you wrote, so no currency was recorded.");
			return null;
		}
		return code;
	}

	/** A number is the user's own when it appears in what the user wrote; an explicit zero needs a word like "no" or "none". */
	static boolean groundedNumber(BigDecimal stated, Def def, Set<BigDecimal> numbers, String allText) {
		if (stated.signum() == 0) {
			return NumberText.contains(numbers, BigDecimal.ZERO) || ZERO_WORDS.matcher(allText).find();
		}
		BigDecimal abs = stated.abs();
		if (NumberText.contains(numbers, abs)) {
			return true;
		}
		return def.unit() == DecisionFields.Unit.PROBABILITY && NumberText.contains(numbers, abs.multiply(BigDecimal.valueOf(100)));
	}
}
