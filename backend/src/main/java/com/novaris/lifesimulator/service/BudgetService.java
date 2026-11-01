package com.novaris.lifesimulator.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.UUID;

import jakarta.transaction.Transactional;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.novaris.lifesimulator.dto.budget.BudgetEntryRequest;
import com.novaris.lifesimulator.dto.budget.BudgetEntryResponse;
import com.novaris.lifesimulator.dto.budget.BudgetSummaryResponse;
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
				request.frequency(), request.category().trim());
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
				request.frequency(), request.category().trim());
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

	@Transactional
	public List<BudgetEntryResponse> listIncome() {
		return incomeRepository.findByOwner_Id(currentUser.requireUserId()).stream().map(this::toResponse).toList();
	}

	@Transactional
	public BudgetEntryResponse getIncome(UUID id) {
		return toResponse(findIncome(id));
	}

	@Transactional
	public List<BudgetEntryResponse> listExpenses() {
		return expenseRepository.findByOwner_Id(currentUser.requireUserId()).stream().map(this::toResponse).toList();
	}

	@Transactional
	public BudgetEntryResponse getExpense(UUID id) {
		return toResponse(findExpense(id));
	}

	@Transactional
	public BudgetSummaryResponse summary() {
		List<IncomeEntry> incomes = incomeRepository.findByOwner_Id(currentUser.requireUserId());
		List<ExpenseEntry> expenses = expenseRepository.findByOwner_Id(currentUser.requireUserId());
		BigDecimal monthlyIncome = incomes.stream().map(entry -> monthlyAmount(entry))
				.reduce(BigDecimal.ZERO, (left, right) -> left.add(right));
		BigDecimal monthlyExpenses = expenses.stream().map(entry -> monthlyAmount(entry))
				.reduce(BigDecimal.ZERO, (left, right) -> left.add(right));
		monthlyIncome = money(monthlyIncome);
		monthlyExpenses = money(monthlyExpenses);
		return new BudgetSummaryResponse(monthlyIncome, monthlyExpenses, money(monthlyIncome.subtract(monthlyExpenses)),
				incomes.size(), expenses.size());
	}
	
	public BigDecimal getUserSavingsTarget() {
		UserPreferences prefs = preferencesRepository.findByUserId(currentUser.requireUserId())
				.orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "PREFERENCES_NOT_FOUND", "Preferences not found."));
		return prefs.getSavingsTarget();
	}

	private IncomeEntry findIncome(UUID id) {
		return incomeRepository.findById(id)
				.filter(entry -> entry.getOwner().getId().equals(currentUser.requireUserId()))
				.orElseThrow(() -> notFound("INCOME_NOT_FOUND", "Income entry not found."));
	}

	private ExpenseEntry findExpense(UUID id) {
		return expenseRepository.findById(id)
				.filter(entry -> entry.getOwner().getId().equals(currentUser.requireUserId()))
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
	}

	private void apply(ExpenseEntry entry, BudgetEntryRequest request) {
		entry.setTitle(request.title().trim());
		entry.setAmount(request.amount());
		entry.setFrequency(request.frequency());
		entry.setCategory(request.category().trim());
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
				entry.getCategory(), entry.getCreatedAt(), entry.getUpdatedAt());
	}

	private BudgetEntryResponse toResponse(ExpenseEntry entry) {
		return new BudgetEntryResponse(entry.getId(), entry.getTitle(), entry.getAmount(), entry.getFrequency(),
				entry.getCategory(), entry.getCreatedAt(), entry.getUpdatedAt());
	}

	private BigDecimal money(BigDecimal value) {
		return value.setScale(2, RoundingMode.HALF_UP);
	}

	private ApiException notFound(String code, String message) {
		return new ApiException(HttpStatus.NOT_FOUND, code, message);
	}
}
