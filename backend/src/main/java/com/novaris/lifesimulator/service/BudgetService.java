package com.novaris.lifesimulator.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.novaris.lifesimulator.dto.budget.BudgetEntryRequest;
import com.novaris.lifesimulator.dto.budget.BudgetEntryResponse;
import com.novaris.lifesimulator.dto.budget.BudgetSummaryResponse;
import com.novaris.lifesimulator.dto.budget.BudgetSummaryResponse.CategoryBreakdown;
import com.novaris.lifesimulator.dto.budget.BudgetSummaryResponse.MonthlyTrendPoint;
import com.novaris.lifesimulator.entity.ExpenseEntry;
import com.novaris.lifesimulator.entity.IncomeEntry;
import com.novaris.lifesimulator.entity.UserPreferences;
import com.novaris.lifesimulator.exception.ApiException;
import com.novaris.lifesimulator.repository.ExpenseEntryRepository;
import com.novaris.lifesimulator.repository.IncomeEntryRepository;
import com.novaris.lifesimulator.repository.UserPreferencesRepository;
import com.novaris.lifesimulator.security.CurrentUserService;

@Service
public class BudgetService {

	private static final String MONTHLY = "MONTHLY";
	private static final String WEEKLY = "WEEKLY";
	private static final BigDecimal WEEKS_PER_MONTH = BigDecimal.valueOf(52)
			.divide(BigDecimal.valueOf(12), 10, RoundingMode.HALF_UP);
	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

	private final IncomeEntryRepository incomeRepository;
	private final ExpenseEntryRepository expenseRepository;
	private final UserPreferencesRepository preferencesRepository;
	private final CurrentUserService currentUser;

	public BudgetService(IncomeEntryRepository incomeRepository, ExpenseEntryRepository expenseRepository,
			UserPreferencesRepository preferencesRepository, CurrentUserService currentUser) {
		this.incomeRepository = incomeRepository;
		this.expenseRepository = expenseRepository;
		this.preferencesRepository = preferencesRepository;
		this.currentUser = currentUser;
	}

	@Transactional
	public BudgetEntryResponse createIncome(BudgetEntryRequest request) {
		validateFrequency(request.frequency());
		IncomeEntry entry = new IncomeEntry(currentUser.requireUser(), request.title().trim(), request.amount(),
				request.frequency(), request.category().trim(), request.entryDate());
		return toResponse(incomeRepository.save(entry));
	}

	@Transactional
	public BudgetEntryResponse updateIncome(UUID id, BudgetEntryRequest request) {
		validateFrequency(request.frequency());
		IncomeEntry entry = findIncome(id);
		apply(entry, request);
		return toResponse(incomeRepository.save(entry));
	}

	@Transactional
	public void deleteIncome(UUID id) {
		incomeRepository.delete(findIncome(id));
	}

	@Transactional
	public BudgetEntryResponse createExpense(BudgetEntryRequest request) {
		validateFrequency(request.frequency());
		ExpenseEntry entry = new ExpenseEntry(currentUser.requireUser(), request.title().trim(), request.amount(),
				request.frequency(), request.category().trim(), request.entryDate());
		return toResponse(expenseRepository.save(entry));
	}

	@Transactional
	public BudgetEntryResponse updateExpense(UUID id, BudgetEntryRequest request) {
		validateFrequency(request.frequency());
		ExpenseEntry entry = findExpense(id);
		apply(entry, request);
		return toResponse(expenseRepository.save(entry));
	}

	@Transactional
	public void deleteExpense(UUID id) {
		expenseRepository.delete(findExpense(id));
	}

	@Transactional(readOnly = true)
	public List<BudgetEntryResponse> listIncome() {
		return listIncome(null, null, null);
	}

	@Transactional(readOnly = true)
	public List<BudgetEntryResponse> listIncome(String category, LocalDate from, LocalDate to) {
		return incomeRepository.findByOwner_Id(currentUser.requireUserId()).stream()
				.filter(e -> matchesFilter(e.getCategory(), e.getEntryDate(), category, from, to))
				.map(this::toResponse)
				.toList();
	}

	@Transactional(readOnly = true)
	public BudgetEntryResponse getIncome(UUID id) {
		return toResponse(findIncome(id));
	}

	@Transactional(readOnly = true)
	public List<BudgetEntryResponse> listExpenses() {
		return listExpenses(null, null, null);
	}

	@Transactional(readOnly = true)
	public List<BudgetEntryResponse> listExpenses(String category, LocalDate from, LocalDate to) {
		return expenseRepository.findByOwner_Id(currentUser.requireUserId()).stream()
				.filter(e -> matchesFilter(e.getCategory(), e.getEntryDate(), category, from, to))
				.map(this::toResponse)
				.toList();
	}

	@Transactional(readOnly = true)
	public BudgetEntryResponse getExpense(UUID id) {
		return toResponse(findExpense(id));
	}

	@Transactional(readOnly = true)
	public BudgetSummaryResponse summary() {
		return summary(null, null);
	}

	@Transactional(readOnly = true)
	public BudgetSummaryResponse summary(LocalDate from, LocalDate to) {
		UUID userId = currentUser.requireUserId();
		List<IncomeEntry> incomes = incomeRepository.findByOwner_Id(userId).stream()
				.filter(e -> matchesFilter(e.getCategory(), e.getEntryDate(), null, from, to))
				.toList();
		List<ExpenseEntry> expenses = expenseRepository.findByOwner_Id(userId).stream()
				.filter(e -> matchesFilter(e.getCategory(), e.getEntryDate(), null, from, to))
				.toList();

		BigDecimal monthlyIncome = money(incomes.stream()
				.map(this::monthlyAmount)
				.reduce(BigDecimal.ZERO, BigDecimal::add));
		BigDecimal monthlyExpenses = money(expenses.stream()
				.map(this::monthlyAmount)
				.reduce(BigDecimal.ZERO, BigDecimal::add));
		BigDecimal balance = money(monthlyIncome.subtract(monthlyExpenses));
		BigDecimal savingsTarget = preferencesRepository.findByUserId(userId)
				.map(UserPreferences::getSavingsTarget)
				.orElse(BigDecimal.ZERO);
		BigDecimal utilization = monthlyIncome.compareTo(BigDecimal.ZERO) > 0
				? monthlyExpenses.multiply(HUNDRED).divide(monthlyIncome, 2, RoundingMode.HALF_UP)
				: BigDecimal.ZERO;

		List<CategoryBreakdown> expenseCategories = buildCategoryBreakdown(
				expenses.stream().map(e -> Map.entry(e.getCategory(), monthlyAmount(e))).toList(),
				monthlyExpenses);
		List<CategoryBreakdown> incomeCategories = buildCategoryBreakdown(
				incomes.stream().map(e -> Map.entry(e.getCategory(), monthlyAmount(e))).toList(),
				monthlyIncome);
		List<MonthlyTrendPoint> trends = buildTrends(incomes, expenses);

		return new BudgetSummaryResponse(
				monthlyIncome,
				monthlyExpenses,
				balance,
				incomes.size(),
				expenses.size(),
				money(savingsTarget),
				utilization,
				expenseCategories,
				incomeCategories,
				trends);
	}

	@Transactional(readOnly = true)
	public BigDecimal getUserSavingsTarget() {
		return preferencesRepository.findByUserId(currentUser.requireUserId())
				.map(UserPreferences::getSavingsTarget)
				.orElse(BigDecimal.ZERO);
	}

	@Transactional(readOnly = true)
	public BigDecimal getUserWeeklyCapacityHours() {
		return preferencesRepository.findByUserId(currentUser.requireUserId())
				.map(UserPreferences::getWeeklyCapacityHours)
				.orElse(new BigDecimal("40.00"));
	}

	private List<CategoryBreakdown> buildCategoryBreakdown(List<Map.Entry<String, BigDecimal>> rows, BigDecimal total) {
		Map<String, BigDecimal> byCategory = new LinkedHashMap<>();
		for (var row : rows) {
			byCategory.merge(row.getKey(), row.getValue(), BigDecimal::add);
		}
		return byCategory.entrySet().stream()
				.sorted(Map.Entry.<String, BigDecimal>comparingByValue(Comparator.reverseOrder()))
				.map(e -> {
					BigDecimal amount = money(e.getValue());
					BigDecimal pct = total.compareTo(BigDecimal.ZERO) > 0
							? amount.multiply(HUNDRED).divide(total, 2, RoundingMode.HALF_UP)
							: BigDecimal.ZERO;
					return new CategoryBreakdown(e.getKey(), amount, pct);
				})
				.toList();
	}

	private List<MonthlyTrendPoint> buildTrends(List<IncomeEntry> incomes, List<ExpenseEntry> expenses) {
		TreeSet<YearMonth> months = new TreeSet<>();
		incomes.forEach(i -> months.add(YearMonth.from(i.getEntryDate() == null ? LocalDate.now() : i.getEntryDate())));
		expenses.forEach(e -> months.add(YearMonth.from(e.getEntryDate() == null ? LocalDate.now() : e.getEntryDate())));
		return months.stream().map(ym -> {
			BigDecimal inc = money(incomes.stream()
					.filter(i -> YearMonth.from(i.getEntryDate() == null ? LocalDate.now() : i.getEntryDate()).equals(ym))
					.map(this::monthlyAmount)
					.reduce(BigDecimal.ZERO, BigDecimal::add));
			BigDecimal exp = money(expenses.stream()
					.filter(e -> YearMonth.from(e.getEntryDate() == null ? LocalDate.now() : e.getEntryDate()).equals(ym))
					.map(this::monthlyAmount)
					.reduce(BigDecimal.ZERO, BigDecimal::add));
			return new MonthlyTrendPoint(ym.toString(), inc, exp, money(inc.subtract(exp)));
		}).toList();
	}

	private boolean matchesFilter(String entryCategory, LocalDate entryDate, String category, LocalDate from, LocalDate to) {
		if (category != null && !category.isBlank() && !category.trim().equalsIgnoreCase(entryCategory)) {
			return false;
		}
		LocalDate date = entryDate == null ? LocalDate.now() : entryDate;
		if (from != null && date.isBefore(from)) {
			return false;
		}
		if (to != null && date.isAfter(to)) {
			return false;
		}
		return true;
	}

	private IncomeEntry findIncome(UUID id) {
		UUID userId = currentUser.requireUserId();
		return incomeRepository.findById(id)
				.filter(entry -> entry.getOwner().getId().equals(userId))
				.orElseThrow(() -> notFound("INCOME_NOT_FOUND", "Income entry not found."));
	}

	private ExpenseEntry findExpense(UUID id) {
		UUID userId = currentUser.requireUserId();
		return expenseRepository.findById(id)
				.filter(entry -> entry.getOwner().getId().equals(userId))
				.orElseThrow(() -> notFound("EXPENSE_NOT_FOUND", "Expense entry not found."));
	}

	private void validateFrequency(String frequency) {
		if (!MONTHLY.equals(frequency) && !WEEKLY.equals(frequency)) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_FREQUENCY",
					"Frequency must be MONTHLY or WEEKLY.");
		}
	}

	private void apply(IncomeEntry entry, BudgetEntryRequest request) {
		entry.setTitle(request.title().trim());
		entry.setAmount(request.amount());
		entry.setFrequency(request.frequency());
		entry.setCategory(request.category().trim());
		if (request.entryDate() != null) {
			entry.setEntryDate(request.entryDate());
		}
	}

	private void apply(ExpenseEntry entry, BudgetEntryRequest request) {
		entry.setTitle(request.title().trim());
		entry.setAmount(request.amount());
		entry.setFrequency(request.frequency());
		entry.setCategory(request.category().trim());
		if (request.entryDate() != null) {
			entry.setEntryDate(request.entryDate());
		}
	}

	private BigDecimal monthlyAmount(IncomeEntry entry) {
		return monthlyAmount(entry.getAmount(), entry.getFrequency());
	}

	private BigDecimal monthlyAmount(ExpenseEntry entry) {
		return monthlyAmount(entry.getAmount(), entry.getFrequency());
	}

	private BigDecimal monthlyAmount(BigDecimal amount, String frequency) {
		return money(WEEKLY.equals(frequency) ? amount.multiply(WEEKS_PER_MONTH) : amount);
	}

	private BudgetEntryResponse toResponse(IncomeEntry entry) {
		return new BudgetEntryResponse(entry.getId(), entry.getTitle(), entry.getAmount(), entry.getFrequency(),
				entry.getCategory(), entry.getEntryDate(), entry.getCreatedAt(), entry.getUpdatedAt());
	}

	private BudgetEntryResponse toResponse(ExpenseEntry entry) {
		return new BudgetEntryResponse(entry.getId(), entry.getTitle(), entry.getAmount(), entry.getFrequency(),
				entry.getCategory(), entry.getEntryDate(), entry.getCreatedAt(), entry.getUpdatedAt());
	}

	private BigDecimal money(BigDecimal value) {
		return value.setScale(2, RoundingMode.HALF_UP);
	}

	private ApiException notFound(String code, String message) {
		return new ApiException(HttpStatus.NOT_FOUND, code, message);
	}
}
