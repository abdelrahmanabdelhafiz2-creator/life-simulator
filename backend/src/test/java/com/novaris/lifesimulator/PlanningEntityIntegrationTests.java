package com.novaris.lifesimulator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import com.novaris.lifesimulator.testsupport.TestAccounts.Account;

import tools.jackson.databind.JsonNode;

/** Companies and platforms and their data points: validation, duplicates, dependencies and ownership. */
class PlanningEntityIntegrationTests extends AgentIntegrationTestBase {

	private String company(Account a, String name) throws Exception {
		return postOk(a, "/api/v1/entities", "{\"name\":\"" + name + "\",\"entityType\":\"COMPANY\"}").get("id").asString();
	}

	private MvcResult item(Account a, String entity, String body) throws Exception {
		return postRaw(a, "/api/v1/entities/" + entity + "/items", body);
	}

	private String objective(Account a, String entity, String name, String extra) throws Exception {
		return read(item(a, entity, "{\"kind\":\"OBJECTIVE\",\"name\":\"" + name + "\",\"hours\":10,\"amount\":500" + extra + "}")).get("id").asString();
	}

	@Test
	void an_entity_is_created_listed_renamed_and_deleted_with_its_items() throws Exception {
		Account a = newAccount("crud");
		JsonNode created = postOk(a, "/api/v1/entities", "{\"name\":\"  Acme Ltd \",\"entityType\":\"company\",\"description\":\"  \"}");
		String id = created.get("id").asString();
		assertEquals("Acme Ltd", created.get("name").asString());
		assertEquals("COMPANY", created.get("entityType").asString());
		assertTrue(created.get("description").isNull() || created.get("description").asString().isEmpty(), "a blank description is stored as nothing");

		assertEquals(201, item(a, id, "{\"kind\":\"INFLOW\",\"name\":\"Revenue\",\"amount\":9000}").getResponse().getStatus());
		assertEquals(1, getOk(a, "/api/v1/entities").get(0).get("itemCount").asInt());

		JsonNode renamed = putOk(a, "/api/v1/entities/" + id, "{\"name\":\"Acme Group\",\"entityType\":\"COMPANY\"}");
		assertEquals("Acme Group", renamed.get("name").asString());

		assertEquals(204, deleteRaw(a, "/api/v1/entities/" + id).getResponse().getStatus());
		assertEquals(0, jdbc.queryForObject("select count(*) from entity_items where entity_id = ?::uuid", Integer.class, id));
		assertEquals(404, getRaw(a, "/api/v1/entities/" + id).getResponse().getStatus());
	}

	@Test
	void your_own_plan_is_not_an_entity_and_names_are_unique_per_account() throws Exception {
		Account a = newAccount("names");
		MvcResult individual = postRaw(a, "/api/v1/entities", "{\"name\":\"Me\",\"entityType\":\"INDIVIDUAL\"}");
		assertEquals(400, individual.getResponse().getStatus());
		assertEquals("INVALID_ENTITY_DATA", read(individual).get("code").asString());
		assertEquals(400, postRaw(a, "/api/v1/entities", "{\"name\":\"Me\",\"entityType\":\"GOVERNMENT\"}").getResponse().getStatus());
		assertEquals(400, postRaw(a, "/api/v1/entities", "{\"name\":\"  \",\"entityType\":\"COMPANY\"}").getResponse().getStatus());

		company(a, "Acme");
		MvcResult twice = postRaw(a, "/api/v1/entities", "{\"name\":\"Acme\",\"entityType\":\"PLATFORM\"}");
		assertEquals(409, twice.getResponse().getStatus());
		assertEquals("ENTITY_NAME_TAKEN", read(twice).get("code").asString());

		Account b = newAccount("names2");
		assertEquals(201, postRaw(b, "/api/v1/entities", "{\"name\":\"Acme\",\"entityType\":\"COMPANY\"}").getResponse().getStatus(), "another account may use the same name");
	}

	@Test
	void each_kind_demands_the_figures_it_needs_and_refuses_impossible_ones() throws Exception {
		Account a = newAccount("kinds");
		String e = company(a, "Kinds Inc");
		for (String bad : new String[] {
				"{\"kind\":\"COMMITMENT\",\"name\":\"No hours\"}",
				"{\"kind\":\"INFLOW\",\"name\":\"No amount\"}",
				"{\"kind\":\"RISK\",\"name\":\"Nothing at stake\"}",
				"{\"kind\":\"INFLOW\",\"name\":\"Negative\",\"amount\":-5}",
				"{\"kind\":\"COMMITMENT\",\"name\":\"Negative hours\",\"hours\":-1}",
				"{\"kind\":\"COMMITMENT\",\"name\":\"Too many hours\",\"hours\":99999999}",
				"{\"kind\":\"TELEPORT\",\"name\":\"Unknown kind\",\"amount\":1}",
				"{\"kind\":\"OBJECTIVE\",\"name\":\"Bad priority\",\"priority\":\"URGENT\"}",
				"{\"kind\":\"OBJECTIVE\",\"name\":\"Bad status\",\"status\":\"DONE\"}",
				"{\"kind\":\"INFLOW\",\"name\":\"Bad certainty\",\"amount\":1,\"certainty\":\"SURE\"}"}) {
			int status = item(a, e, bad).getResponse().getStatus();
			assertEquals(400, status, bad);
		}
		// A probability outside 0..1 is rejected by request validation before it reaches the service.
		assertEquals(400, item(a, e, "{\"kind\":\"RISK\",\"name\":\"Odd odds\",\"amount\":10,\"probability\":1.5}").getResponse().getStatus());
		assertEquals(0, getOk(a, "/api/v1/entities/" + e + "/items").size(), "nothing was saved by a refused request");
	}

	@Test
	void a_risk_keeps_an_unknown_probability_unknown() throws Exception {
		Account a = newAccount("risk");
		String e = company(a, "Risky Ltd");
		JsonNode unknown = read(item(a, e, "{\"kind\":\"RISK\",\"name\":\"Key client leaves\",\"amount\":2000}"));
		assertTrue(!unknown.has("probability") || unknown.get("probability").isNull(), "no probability was given, so none is stored");
		JsonNode known = read(item(a, e, "{\"kind\":\"RISK\",\"name\":\"Outage\",\"amount\":500,\"probability\":0.2}"));
		assertEquals(0, new java.math.BigDecimal("0.2").compareTo(known.get("probability").decimalValue()));
	}

	@Test
	void the_same_item_cannot_be_added_twice_but_can_be_changed() throws Exception {
		Account a = newAccount("dupitem");
		String e = company(a, "Dup Inc");
		String body = "{\"kind\":\"OUTFLOW\",\"name\":\"Rent\",\"amount\":1200}";
		JsonNode first = read(item(a, e, body));
		MvcResult again = item(a, e, body);
		assertEquals(409, again.getResponse().getStatus());
		assertEquals("ENTITY_ITEM_EXISTS", read(again).get("code").asString());

		JsonNode changed = putOk(a, "/api/v1/entities/" + e + "/items/" + first.get("id").asString(), "{\"kind\":\"OUTFLOW\",\"name\":\"Rent\",\"amount\":1350.5}");
		assertEquals(0, new java.math.BigDecimal("1350.50").compareTo(changed.get("amount").decimalValue()));
		assertEquals(1, getOk(a, "/api/v1/entities/" + e + "/items").size());
	}

	@Test
	void objective_dependencies_must_stay_inside_the_entity_and_never_form_a_cycle() throws Exception {
		Account a = newAccount("deps");
		String e = company(a, "Deps Inc");
		String first = objective(a, e, "Build MVP", "");
		String second = objective(a, e, "Launch", ",\"dependsOnItemId\":\"" + first + "\"");

		// first -> second -> first would be a cycle
		MvcResult cycle = putRaw(a, "/api/v1/entities/" + e + "/items/" + first,
				"{\"kind\":\"OBJECTIVE\",\"name\":\"Build MVP\",\"hours\":10,\"amount\":500,\"dependsOnItemId\":\"" + second + "\"}");
		assertEquals(409, cycle.getResponse().getStatus());
		assertEquals("CIRCULAR_DEPENDENCY", read(cycle).get("code").asString());

		MvcResult self = putRaw(a, "/api/v1/entities/" + e + "/items/" + first,
				"{\"kind\":\"OBJECTIVE\",\"name\":\"Build MVP\",\"hours\":10,\"amount\":500,\"dependsOnItemId\":\"" + first + "\"}");
		assertEquals(400, self.getResponse().getStatus());

		// A prerequisite from another entity or another account is refused as if it did not exist.
		String other = company(a, "Other Inc");
		MvcResult crossEntity = item(a, other, "{\"kind\":\"OBJECTIVE\",\"name\":\"X\",\"hours\":1,\"dependsOnItemId\":\"" + first + "\"}");
		assertEquals(400, crossEntity.getResponse().getStatus());
		Account b = newAccount("deps2");
		String bEntity = company(b, "B Inc");
		MvcResult crossAccount = item(b, bEntity, "{\"kind\":\"OBJECTIVE\",\"name\":\"Y\",\"hours\":1,\"dependsOnItemId\":\"" + first + "\"}");
		assertEquals(400, crossAccount.getResponse().getStatus());

		// Deleting the prerequisite releases the dependent objective instead of deleting it.
		assertEquals(204, deleteRaw(a, "/api/v1/entities/" + e + "/items/" + first).getResponse().getStatus());
		JsonNode left = getOk(a, "/api/v1/entities/" + e + "/items");
		assertEquals(1, left.size());
		assertEquals(second, left.get(0).get("id").asString());
		assertTrue(left.get(0).get("dependsOnItemId").isNull());
	}

	@Test
	void another_account_cannot_read_change_or_delete_an_entity_or_its_items() throws Exception {
		Account a = newAccount("ownA");
		Account b = newAccount("ownB");
		String e = company(a, "Mine");
		String itemId = read(item(a, e, "{\"kind\":\"INFLOW\",\"name\":\"Revenue\",\"amount\":1}")).get("id").asString();

		assertEquals(404, getRaw(b, "/api/v1/entities/" + e).getResponse().getStatus());
		assertEquals(404, getRaw(b, "/api/v1/entities/" + e + "/items").getResponse().getStatus());
		assertEquals(404, putRaw(b, "/api/v1/entities/" + e, "{\"name\":\"Stolen\",\"entityType\":\"COMPANY\"}").getResponse().getStatus());
		assertEquals(404, item(b, e, "{\"kind\":\"INFLOW\",\"name\":\"Planted\",\"amount\":1}").getResponse().getStatus());
		assertEquals(404, putRaw(b, "/api/v1/entities/" + e + "/items/" + itemId, "{\"kind\":\"INFLOW\",\"name\":\"Revenue\",\"amount\":999}").getResponse().getStatus());
		assertEquals(404, deleteRaw(b, "/api/v1/entities/" + e + "/items/" + itemId).getResponse().getStatus());
		assertEquals(404, deleteRaw(b, "/api/v1/entities/" + e).getResponse().getStatus());
		assertEquals(0, getOk(b, "/api/v1/entities").size());
		assertEquals(0, new java.math.BigDecimal("1").compareTo(getOk(a, "/api/v1/entities/" + e + "/items").get(0).get("amount").decimalValue()));
	}
}
