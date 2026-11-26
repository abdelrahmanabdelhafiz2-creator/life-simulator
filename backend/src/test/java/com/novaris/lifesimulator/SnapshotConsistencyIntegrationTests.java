package com.novaris.lifesimulator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.novaris.lifesimulator.repository.ScheduleEventRepository;
import com.novaris.lifesimulator.testsupport.TestAccounts;
import com.novaris.lifesimulator.testsupport.TestAccounts.Account;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The plan snapshot is several SQL reads. This proves they see ONE database state: right after the snapshot's first
 * table read, a hook commits a new goal on a separate connection (a concurrent writer). Under READ COMMITTED the
 * following goals read would see it and the result would mix two states; under REPEATABLE READ it must not.
 */
@SpringBootTest
@AutoConfigureMockMvc
class SnapshotConsistencyIntegrationTests {

	/** Runs once, immediately after the next read of the user's schedule events (the first table read of the snapshot). */
	static final AtomicReference<Runnable> AFTER_EVENTS_READ = new AtomicReference<>();

	@TestConfiguration
	static class HookConfig {
		@Bean
		static BeanPostProcessor scheduleEventReadHook() {
			return new BeanPostProcessor() {
				@Override
				public Object postProcessAfterInitialization(Object bean, String beanName) {
					if (!(bean instanceof ScheduleEventRepository repository)) {
						return bean;
					}
					return Proxy.newProxyInstance(ScheduleEventRepository.class.getClassLoader(),
							new Class<?>[] { ScheduleEventRepository.class }, (proxy, method, args) -> {
								Object result;
								try {
									result = method.invoke(repository, args);
								}
								catch (InvocationTargetException e) {
									throw e.getCause();
								}
								if (method.getName().equals("findByOwner_Id")) {
									Runnable hook = AFTER_EVENTS_READ.getAndSet(null);
									if (hook != null) {
										hook.run();
									}
								}
								return result;
							});
				}
			};
		}
	}

	@Autowired
	private MockMvc mvc;
	@Autowired
	private ObjectMapper json;
	@Autowired
	private JdbcTemplate jdbc;

	private Account account;
	private UUID userId;

	@BeforeEach
	void register() throws Exception {
		account = TestAccounts.registerAndLogin(mvc, "snapshot");
		userId = UUID.fromString(read(mvc.perform(get("/api/v1/users/me").session(account.session()))
				.andExpect(status().isOk())).get("userId").asText());
		mvc.perform(post("/api/v1/goals").with(csrf()).session(account.session()).contentType("application/json").content("""
				{"title":"Goal A","description":"","category":"Work","priority":"HIGH","targetDate":"2030-01-01",
				 "requiredWeeklyHours":5,"estimatedBudget":0,"status":"IN_PROGRESS","progressPercent":0}
				""")).andExpect(status().isCreated());
	}

	@AfterEach
	void cleanUp() throws Exception {
		AFTER_EVENTS_READ.set(null);
		TestAccounts.delete(mvc, account);
	}

	private JsonNode read(ResultActions result) throws Exception {
		return json.readTree(result.andReturn().getResponse().getContentAsString());
	}

	private BigDecimal requiredHours() throws Exception {
		JsonNode body = read(mvc.perform(post("/api/v1/scenarios/evaluate").with(csrf()).session(account.session())
				.contentType("application/json").content("{}")).andExpect(status().isOk()));
		return body.get("baseline").get("requiredGoalHours").decimalValue();
	}

	/** Commits a second goal (7 h) on a different connection/thread, exactly like a concurrent request would. */
	private Runnable concurrentGoalInsert() {
		return () -> {
			AtomicReference<Throwable> failure = new AtomicReference<>();
			Thread writer = new Thread(() -> {
				try {
					jdbc.update("""
							insert into life_goals (owner_user_id, title, category, priority, target_date,
							  required_weekly_hours, estimated_budget, status, progress_percent)
							values (?, 'Goal B (concurrent)', 'Work', 'HIGH', date '2030-01-01', 7, 0, 'IN_PROGRESS', 0)
							""", userId);
				}
				catch (Throwable t) {
					failure.set(t);
				}
			});
			writer.start();
			try {
				writer.join(15_000);
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			if (failure.get() != null) {
				throw new IllegalStateException("concurrent insert failed", failure.get());
			}
		};
	}

	@Test
	void a_goal_committed_by_a_concurrent_request_in_the_middle_of_the_snapshot_is_not_mixed_in() throws Exception {
		AFTER_EVENTS_READ.set(concurrentGoalInsert());

		BigDecimal duringSnapshot = requiredHours();

		assertEquals(0, new BigDecimal("5.00").compareTo(duringSnapshot),
				"the snapshot must show the state at its start (5 h), not a mix with the goal committed during it: " + duringSnapshot);
		assertEquals(0, AFTER_EVENTS_READ.get() == null ? 0 : 1, "the hook must have fired (the concurrent write happened)");
		assertEquals(0, new BigDecimal("12.00").compareTo(requiredHours()),
				"the concurrent goal really was committed: the next evaluation sees it");
	}

	@Test
	void the_saved_scenario_evaluation_and_the_conflict_endpoint_are_consistent_too() throws Exception {
		JsonNode scenario = read(mvc.perform(post("/api/v1/scenarios").with(csrf()).session(account.session())
				.contentType("application/json").content("{\"name\":\"S\",\"modifications\":{\"MONTHLY_INCOME\":1}}"))
				.andExpect(status().isCreated()));
		String id = scenario.get("id").asText();

		AFTER_EVENTS_READ.set(concurrentGoalInsert());
		JsonNode saved = read(mvc.perform(get("/api/v1/scenarios/" + id + "/evaluate").session(account.session()))
				.andExpect(status().isOk()));
		assertEquals(0, new BigDecimal("5.00").compareTo(saved.get("baseline").get("requiredGoalHours").decimalValue()));
		assertEquals(0, new BigDecimal("5.00").compareTo(saved.get("scenario").get("requiredGoalHours").decimalValue()));
	}
}
