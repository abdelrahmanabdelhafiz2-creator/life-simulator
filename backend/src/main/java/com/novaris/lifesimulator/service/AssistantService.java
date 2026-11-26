package com.novaris.lifesimulator.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.novaris.lifesimulator.dto.assistant.AssistantRequest;
import com.novaris.lifesimulator.dto.assistant.AssistantResponse;
import com.novaris.lifesimulator.dto.assistant.AssistantResponse.DeterministicAnalysis;
import com.novaris.lifesimulator.dto.assistant.AssistantResponse.DraftPayload;
import com.novaris.lifesimulator.dto.assistant.AssistantResponse.NavigationLink;
import com.novaris.lifesimulator.dto.assistant.AssistantStatusResponse;
import com.novaris.lifesimulator.dto.budget.BudgetSummaryResponse;
import com.novaris.lifesimulator.dto.conflict.ConflictResponse;
import com.novaris.lifesimulator.entity.LifeGoal;
import com.novaris.lifesimulator.entity.ScheduleEvent;
import com.novaris.lifesimulator.repository.LifeGoalRepository;
import com.novaris.lifesimulator.repository.ScheduleEventRepository;
import com.novaris.lifesimulator.security.CurrentUserService;

@Service
public class AssistantService {

	private static final Logger log = LoggerFactory.getLogger(AssistantService.class);
	/** Groups: 1 = optional currency symbol, 2 = the number, 3 = optional "k" (thousands) suffix. */
	private static final Pattern AMOUNT_PATTERN = Pattern.compile("([$€£]\\s*)?(\\d[\\d,]*(?:\\.\\d+)?)(\\s*k\\b)?", Pattern.CASE_INSENSITIVE);
	/** A number directly followed by one of these belongs to a duration, a percentage or a clock time. */
	private static final Pattern UNIT_AFTER = Pattern.compile("^\\s*(?:hours?|hrs?|h|days?|weeks?|months?|years?|%|am|pm|minutes?|mins?)\\b|^\\s*%", Pattern.CASE_INSENSITIVE);
	/** A number directly preceded by one of these is a duration or a clock time ("in 3", "within 2", "at 9"). */
	private static final Pattern TIME_OR_DURATION_BEFORE = Pattern.compile("\\b(?:within|in|over|next|at|from|starting|for)\\s+$", Pattern.CASE_INSENSITIVE);
	private static final int MAX_YEARS = 100;
	private static final int MAX_DAYS = MAX_YEARS * 366;
	private static final Pattern HOURS_PATTERN = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*(?:hours?|hrs?|h)\\b", Pattern.CASE_INSENSITIVE);
	private static final Pattern WITHIN_PATTERN = Pattern.compile("\\b(?:within|in|over|next)\\s+(\\d+|one|two|three|four|five|six|seven|eight|nine|ten|twelve)\\s+(day|week|month|year)s?\\b", Pattern.CASE_INSENSITIVE);
	private static final Pattern TIME_PATTERN = Pattern.compile("\\b(?:at|from|starting)\\s+(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?\\b", Pattern.CASE_INSENSITIVE);
	private static final Map<String, Integer> WORDS = Map.ofEntries(
			Map.entry("one", 1), Map.entry("two", 2), Map.entry("three", 3), Map.entry("four", 4),
			Map.entry("five", 5), Map.entry("six", 6), Map.entry("seven", 7), Map.entry("eight", 8),
			Map.entry("nine", 9), Map.entry("ten", 10), Map.entry("twelve", 12));

	private final String providerName;
	private final String apiKey;
	private final String model;
	private final LifeGoalRepository goalRepository;
	private final ScheduleEventRepository scheduleRepository;
	private final BudgetService budgetService;
	private final ConflictDetectionService conflictDetectionService;
	private final CurrentUserService currentUser;

	public AssistantService(
			@Value("${lifesimulator.ai.provider:gemini}") String providerName,
			@Value("${lifesimulator.ai.api-key:}") String apiKey,
			@Value("${lifesimulator.ai.model:}") String model,
			LifeGoalRepository goalRepository,
			ScheduleEventRepository scheduleRepository,
			BudgetService budgetService,
			ConflictDetectionService conflictDetectionService,
			CurrentUserService currentUser) {
		this.providerName = providerName;
		this.apiKey = apiKey == null ? "" : apiKey.trim();
		this.model = model;
		this.goalRepository = goalRepository;
		this.scheduleRepository = scheduleRepository;
		this.budgetService = budgetService;
		this.conflictDetectionService = conflictDetectionService;
		this.currentUser = currentUser;
	}

	public AssistantStatusResponse status() {
		// No outbound AI call exists in this application: requests are always interpreted by the deterministic
		// parser below and nothing leaves the server. The key only records that a provider has been configured, so
		// the message must not claim it is used.
		boolean configured = !apiKey.isBlank();
		// Conversational AI is provided by the LifeSimulatorAgent (see /api/v1/ai/status and /api/v1/agent). This
		// endpoint is the deterministic parser, which never calls a model, so it must not claim otherwise.
		String message = (configured
				? "An AI provider key (" + providerName + (model.isBlank() ? "" : " / " + model) + ") is configured for the platform, but this endpoint does not use it: no external AI provider is called here. "
				: "No external AI provider is called by this endpoint. ")
				+ "Requests are interpreted by the deterministic server-side parser, nothing leaves the server, and authoritative financial and conflict calculations remain in the backend services. "
				+ "AI conversation is handled by the Life Simulator Agent; see /api/v1/ai/status for the provider in use.";
		return new AssistantStatusResponse(configured, providerName, model, true, message);
	}

	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public AssistantResponse interpret(AssistantRequest request) {
		UUID userId = currentUser.requireUserId();
		String raw = request.message().trim();
		String lower = raw.toLowerCase(Locale.ROOT);
		log.info("assistant_interpret userId={} length={}", userId, raw.length());

		List<LifeGoal> goals = goalRepository.findByOwner_Id(userId);
		List<ScheduleEvent> events = scheduleRepository.findByOwner_Id(userId);
		BudgetSummaryResponse budget = budgetService.summary();
		BigDecimal capacity = PlanningCalculator.scale2(budgetService.getUserWeeklyCapacityHours());
		BigDecimal committed = PlanningCalculator.committedWeeklyHours(events);
		BigDecimal available = PlanningCalculator.availableWeeklyHours(capacity, committed);
		BigDecimal requiredGoalHours = PlanningCalculator.requiredWeeklyHours(goals);

		List<String> notes = new ArrayList<>();
		List<String> missing = new ArrayList<>();
		String providerStatus = status().message();

		if (lower.contains("unnecessary expense") || lower.contains("my budget") || lower.contains("how much can i save")) {
			return analysisResponse("budget-status", providerStatus, buildBudgetAnalysis(budget), notes, missing);
		}
		if (lower.contains("conflict") || lower.contains("what's wrong") || lower.contains("what is wrong")) {
			List<ConflictResponse> conflicts = conflictDetectionService.detectConflicts(null);
			List<String> lines = conflicts.isEmpty()
					? List.of("No time, budget, deadline, dependency, or schedule conflicts were detected in your persisted data.")
					: conflicts.stream().map(c -> c.title() + " (" + c.severity() + "): " + c.explanation()).toList();
			return analysisResponse("conflicts", providerStatus,
					new DeterministicAnalysis(conflicts.size() + " active conflicts", lines,
							List.of(new NavigationLink("Open Conflict Center", "/conflicts"))),
					notes, missing);
		}
		if ((lower.contains("can i") || lower.contains("do i have") || lower.contains("free time"))
				&& (lower.contains("fit") || lower.contains("time") || lower.contains("hours") || lower.contains("commitment"))) {
			BigDecimal askedHours = extractHours(raw);
			BigDecimal balance = PlanningCalculator.weeklyTimeBalance(available, requiredGoalHours);
			List<String> lines = new ArrayList<>();
			lines.add("Available weekly time after commitments: " + available + " h (" + committed + " h committed of " + capacity + " h capacity).");
			lines.add("Active goals require " + PlanningCalculator.formatHours(requiredGoalHours) + " h/week, leaving a weekly time balance of " + balance + " h.");
			if (askedHours != null) {
				BigDecimal asked = PlanningCalculator.scale2(askedHours);
				BigDecimal after = PlanningCalculator.scale2(balance.subtract(asked));
				lines.add(after.compareTo(BigDecimal.ZERO) >= 0
						? "A " + PlanningCalculator.formatHours(asked) + " h commitment fits with " + after + " h/week remaining."
						: "A " + PlanningCalculator.formatHours(asked) + " h commitment causes a weekly deficit of " + after.abs() + " h.");
			}
			return analysisResponse("capacity", providerStatus,
					new DeterministicAnalysis("Weekly time capacity", lines,
							List.of(new NavigationLink("Open Schedule", "/schedule"), new NavigationLink("Explore What If?", "/what-if/new"))),
					notes, missing);
		}
		if (lower.contains("organize") && lower.contains("week")) {
			List<String> lines = List.of(
					"You have " + events.size() + " persisted schedule commitments totaling " + committed + " weekly-equivalent hours.",
					"Available time for goals: " + available + " h/week against " + requiredGoalHours + " h/week required by active goals.");
			return analysisResponse("organize-week", providerStatus,
					new DeterministicAnalysis("Weekly schedule summary", lines,
							List.of(new NavigationLink("Open Schedule", "/schedule"))),
					notes, missing);
		}
		if (lower.contains("organize") && lower.contains("goal")) {
			long active = goals.stream().filter(g -> !"COMPLETED".equals(g.getStatus())).count();
			List<String> lines = List.of(
					"You have " + active + " active goals requiring " + requiredGoalHours + " h/week.",
					"Available weekly time after commitments is " + available + " h.");
			return analysisResponse("organize-goals", providerStatus,
					new DeterministicAnalysis("Goals overview", lines,
							List.of(new NavigationLink("Open Life Map", "/life-map"))),
					notes, missing);
		}

		// What-if intent
		if (lower.contains("what if") || lower.contains("what happens if") || lower.contains("simulate")
				|| ((lower.contains("reduce") || lower.contains("increase")) && (lower.contains("expense") || lower.contains("income")))) {
			Map<String, Object> fields = new LinkedHashMap<>();
			BigDecimal amount = extractAmount(raw);
			boolean down = lower.contains("reduce") || lower.contains("cut") || lower.contains("lower");
			if (lower.contains("expense") && amount != null) {
				fields.put("MONTHLY_EXPENSES", adjusted(budget.totalMonthlyExpenses(), amount, down));
			} else if (lower.contains("income") && amount != null) {
				fields.put("MONTHLY_INCOME", adjusted(budget.totalMonthlyIncome(), amount, down));
			} else {
				missing.add("Scenario modification amount");
			}
			fields.put("name", down ? "Reduce monthly expenses" : "Scenario simulation");
			return new AssistantResponse("what-if", false, providerStatus, true,
					new DraftPayload("scenario", fields, List.of()), null, notes, missing);
		}

		// Schedule event intent
		List<Integer> days = extractDays(lower);
		if (!days.isEmpty() && (lower.contains("commitment") || lower.contains("class") || lower.contains("work")
				|| lower.contains("university") || lower.contains("gym") || lower.contains("on "))) {
			String startTime = extractTime(lower);
			BigDecimal hours = extractHours(raw);
			if (startTime == null) missing.add("Start time");
			if (hours == null) missing.add("Duration");
			Map<String, Object> fields = new LinkedHashMap<>();
			fields.put("title", lower.contains("university") ? "University classes" : lower.contains("work") ? "Work" : "Commitment");
			fields.put("startTime", startTime != null ? startTime : "09:00");
			fields.put("durationMinutes", hours != null ? durationMinutes(hours) : 120);
			fields.put("recurrence", "WEEKLY");
			fields.put("eventType", lower.contains("flexible") ? "FLEXIBLE" : "FIXED");
			fields.put("category", lower.contains("university") ? "Education" : lower.contains("work") ? "Work" : "Personal");
			return new AssistantResponse("create-event", false, providerStatus, true,
					new DraftPayload("event", fields, days), null, notes, missing);
		}

		// Goal intent
		if (lower.contains("save") || lower.contains("goal") || lower.contains("want to") || lower.contains("need to")
				|| lower.contains("learn") || lower.contains("build") || lower.contains("complete")) {
			LocalDate targetDate = extractTargetDate(lower);
			BigDecimal amount = extractAmount(raw);
			BigDecimal hours = extractHours(raw);
			if (targetDate == null) missing.add("Target date");
			if (hours == null) missing.add("Required weekly hours (defaulted to 1)");
			Map<String, Object> fields = new LinkedHashMap<>();
			fields.put("title", raw.length() > 80 ? raw.substring(0, 80) : raw);
			fields.put("description", raw);
			fields.put("category", lower.contains("save") ? "Financial" : lower.contains("university") || lower.contains("learn") ? "Education" : "Personal");
			fields.put("priority", "MEDIUM");
			fields.put("targetDate", targetDate != null ? targetDate.toString() : null);
			fields.put("requiredWeeklyHours", hours != null ? hours : BigDecimal.ONE);
			fields.put("estimatedBudget", amount != null ? amount : BigDecimal.ZERO);
			fields.put("status", "PLANNING");
			fields.put("progressPercent", 0);
			return new AssistantResponse("create-goal", false, providerStatus, true,
					new DraftPayload("goal", fields, List.of()), null, notes, missing);
		}

		return new AssistantResponse("unknown", false, providerStatus, false, null, null, notes, missing);
	}

	private AssistantResponse analysisResponse(String intent, String providerStatus, DeterministicAnalysis analysis,
			List<String> notes, List<String> missing) {
		return new AssistantResponse(intent, false, providerStatus, false, null, analysis, notes, missing);
	}

	private DeterministicAnalysis buildBudgetAnalysis(BudgetSummaryResponse budget) {
		List<String> lines = new ArrayList<>();
		lines.add("Monthly income: $" + budget.totalMonthlyIncome() + ", monthly expenses: $"
				+ budget.totalMonthlyExpenses() + ", remaining balance: $" + budget.remainingMonthlyBalance() + ".");
		lines.add("Savings target: $" + budget.savingsTarget() + ", budget utilization: " + budget.budgetUtilizationPercent() + "%.");
		if (!budget.expenseCategories().isEmpty()) {
			var top = budget.expenseCategories().get(0);
			lines.add("Top expense category: " + top.category() + " ($" + top.monthlyAmount() + "/month, " + top.sharePercent() + "% of expenses).");
		}
		return new DeterministicAnalysis("Authoritative budget summary", lines,
				List.of(new NavigationLink("Open Budget", "/budget"), new NavigationLink("Explore What If?", "/what-if/new")));
	}

	/**
	 * The money amount the user mentioned, as an exact decimal, or null.
	 *
	 * <p>A number marked as money ({@code $}, {@code €}, {@code £} or a {@code k} suffix) wins over a bare number.
	 * A bare number is only used when it is not part of a duration or a time ("5 hours", "in 3 months", "at 9",
	 * "20%"), so "learn guitar 5 hours a week and save $2000" yields 2000 and not 5. Values above the money column's
	 * range are ignored.
	 */
	static BigDecimal extractAmount(String text) {
		Matcher m = AMOUNT_PATTERN.matcher(text);
		BigDecimal firstBare = null;
		while (m.find()) {
			BigDecimal value = parseNumber(m.group(2));
			if (value == null) continue;
			boolean thousands = m.group(3) != null;
			if (thousands) value = value.multiply(BigDecimal.valueOf(1000));
			if (value.compareTo(PlanningCalculator.MAX_AMOUNT_VALUE) > 0) continue;
			boolean marked = thousands || m.group(1) != null;
			if (marked) return PlanningCalculator.scale2(value);
			if (firstBare == null && !belongsToUnitOrTime(text, m.start(), m.end())) {
				firstBare = PlanningCalculator.scale2(value);
			}
		}
		return firstBare;
	}

	/** True when the number at [start, end) is a duration ("5 hours", "in 3 months"), a percentage or a clock time. */
	private static boolean belongsToUnitOrTime(String text, int start, int end) {
		return UNIT_AFTER.matcher(text.substring(end)).lookingAt()
				|| TIME_OR_DURATION_BEFORE.matcher(text.substring(0, start)).find();
	}

	/** Weekly hours mentioned by the user, or null when absent or above a 168-hour week. */
	static BigDecimal extractHours(String text) {
		Matcher m = HOURS_PATTERN.matcher(text);
		if (!m.find()) return null;
		BigDecimal value = parseNumber(m.group(1));
		return value == null || value.compareTo(PlanningCalculator.MAX_WEEKLY_HOURS) > 0 ? null : PlanningCalculator.scale2(value);
	}

	private static BigDecimal parseNumber(String digits) {
		try {
			return new BigDecimal(digits.replace(",", ""));
		}
		catch (NumberFormatException e) {
			return null;
		}
	}

	/** Event duration in minutes, within the 15 to 1440 minutes the schedule accepts. */
	static int durationMinutes(BigDecimal hours) {
		BigDecimal minutes = hours.multiply(BigDecimal.valueOf(60)).setScale(0, RoundingMode.HALF_UP);
		return minutes.max(BigDecimal.valueOf(15)).min(BigDecimal.valueOf(1440)).intValueExact();
	}

	/** {@code current +/- amount}, never below zero. */
	private static BigDecimal adjusted(BigDecimal current, BigDecimal amount, boolean down) {
		BigDecimal next = down ? current.subtract(amount) : current.add(amount);
		return PlanningCalculator.scale2(next.max(BigDecimal.ZERO));
	}

	/** HH:mm, or null when the hour or the minutes are not a real time of day. */
	static String extractTime(String lower) {
		Matcher m = TIME_PATTERN.matcher(lower);
		if (!m.find()) return null;
		int h = Integer.parseInt(m.group(1));
		int minutes = m.group(2) != null ? Integer.parseInt(m.group(2)) : 0;
		String ampm = m.group(3);
		if ("pm".equals(ampm) && h < 12) h += 12;
		if ("am".equals(ampm) && h == 12) h = 0;
		if (h > 23 || minutes > 59) return null;
		return String.format(Locale.ROOT, "%02d:%02d", h, minutes);
	}

	/**
	 * "within three months", "in 2 weeks" and so on, or null. Counts above a sensible planning horizon, and numbers
	 * too large for an int, are ignored instead of overflowing the calendar (which used to end in a 500).
	 */
	static LocalDate extractTargetDate(String lower) {
		Matcher m = WITHIN_PATTERN.matcher(lower);
		if (!m.find()) return null;
		String rawNum = m.group(1).toLowerCase(Locale.ROOT);
		Integer count = WORDS.get(rawNum);
		if (count == null) {
			try {
				count = Integer.parseInt(rawNum);
			}
			catch (NumberFormatException e) {
				return null;
			}
		}
		String unit = m.group(2).toLowerCase(Locale.ROOT);
		LocalDate now = LocalDate.now();
		return switch (unit) {
			case "day" -> count > MAX_DAYS ? null : now.plusDays(count);
			case "week" -> count > MAX_DAYS / 7 ? null : now.plusWeeks(count);
			case "month" -> count > MAX_YEARS * 12 ? null : now.plusMonths(count);
			case "year" -> count > MAX_YEARS ? null : now.plusYears(count);
			default -> count > MAX_YEARS * 12 ? null : now.plusMonths(count);
		};
	}

	private List<Integer> extractDays(String lower) {
		String[] names = {"sunday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday"};
		List<Integer> out = new ArrayList<>();
		for (int i = 0; i < names.length; i++) {
			if (lower.contains(names[i])) out.add(i);
		}
		return out;
	}
}

