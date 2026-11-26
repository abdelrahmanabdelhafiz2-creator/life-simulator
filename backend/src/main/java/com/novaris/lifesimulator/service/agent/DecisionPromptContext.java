package com.novaris.lifesimulator.service.agent;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.novaris.lifesimulator.dto.decision.DecisionInputDtos.ConflictView;
import com.novaris.lifesimulator.dto.decision.DecisionInputDtos.FieldView;
import com.novaris.lifesimulator.dto.decision.DecisionInputDtos.ItemView;
import com.novaris.lifesimulator.dto.decision.DecisionInputDtos.SnapshotView;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.DataCoverage;
import com.novaris.lifesimulator.dto.simulation.SimulationDtos.MetricStatus;
import com.novaris.lifesimulator.service.decision.DecisionFields;
import com.novaris.lifesimulator.service.decision.DecisionFields.Def;
import com.novaris.lifesimulator.service.simulation.DomainConfiguration;

/**
 * The context the two conversation tasks receive besides the Master Prompt: the recorded decision, what the latest message
 * changed, and what can be calculated. It is the persistent record, not the transcript, that carries the facts, so a
 * model that has never seen the earlier messages (another provider, a long conversation) still knows everything that was
 * collected. Everything is built by code from the database; the model contributes nothing to it.
 */
final class DecisionPromptContext {

	private DecisionPromptContext() {
	}

	/** The recorded decision in a compact form: what is known with its source, and what is not recorded. */
	static Map<String, Object> sheet(SnapshotView s) {
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("objective", s.objective());
		out.put("decisionType", s.decisionType());
		// The currency the user used for every money figure below (ISO 4217), or null when the user never named one.
		out.put("currency", s.currencyCode());
		out.put("version", s.version());
		List<Map<String, Object>> recorded = new ArrayList<>();
		List<String> notRecorded = new ArrayList<>();
		for (FieldView f : s.fields()) {
			if ("NOT_SUPPLIED".equals(f.state())) {
				notRecorded.add(f.key() + " (" + f.label() + ")");
			}
			else {
				recorded.add(field(null, f));
			}
		}
		out.put("recorded", recorded);
		out.put("notRecorded", notRecorded);
		List<Map<String, Object>> items = new ArrayList<>();
		for (ItemView item : s.items()) {
			Map<String, Object> row = new LinkedHashMap<>();
			row.put("kind", item.kind());
			row.put("name", item.name());
			List<Map<String, Object>> itemRecorded = new ArrayList<>();
			List<String> itemMissing = new ArrayList<>();
			for (FieldView f : item.fields()) {
				if ("NOT_SUPPLIED".equals(f.state())) {
					itemMissing.add(f.key());
				}
				else {
					itemRecorded.add(field(null, f));
				}
			}
			row.put("recorded", itemRecorded);
			row.put("notRecorded", itemMissing);
			items.add(row);
		}
		out.put("items", items);
		return out;
	}

	private static Map<String, Object> field(String scope, FieldView f) {
		Map<String, Object> row = new LinkedHashMap<>();
		row.put("field", f.key());
		row.put("state", f.state());
		if ("KNOWN".equals(f.state())) {
			row.put("value", f.number() != null ? f.number().stripTrailingZeros().toPlainString() : f.date() != null ? f.date().toString() : f.text());
			row.put("certainty", f.certainty());
		}
		row.put("source", f.source());
		return row;
	}

	/** What can be put in the record, so the extraction cannot name a field that does not exist. */
	static List<Map<String, Object>> supportedFields() {
		List<Map<String, Object>> out = new ArrayList<>();
		for (Def d : DecisionFields.all()) {
			Map<String, Object> row = new LinkedHashMap<>();
			row.put("scope", d.scope().name());
			row.put("field", d.key());
			row.put("type", d.type().name());
			row.put("unit", d.unit().name());
			row.put("meaning", d.label() + ". " + d.help());
			if (d.allowed() != null) {
				row.put("allowed", d.allowed().stream().sorted().toList());
			}
			out.add(row);
		}
		return out;
	}

	static List<Map<String, Object>> conflicts(List<ConflictView> conflicts) {
		List<Map<String, Object>> out = new ArrayList<>();
		for (ConflictView c : conflicts) {
			Map<String, Object> row = new LinkedHashMap<>();
			row.put("item", c.itemLabel());
			row.put("field", c.fieldKey());
			row.put("recordedValue", c.currentText());
			row.put("newStatement", c.proposedText());
			out.add(row);
		}
		return out;
	}

	/** Which calculations the record supports, and what each missing one needs. */
	static Map<String, Object> readiness(DataCoverage coverage) {
		Map<String, Object> out = new LinkedHashMap<>();
		List<String> can = new ArrayList<>();
		List<Map<String, Object>> cannot = new ArrayList<>();
		for (MetricStatus m : coverage.metrics()) {
			if ("UNAVAILABLE".equals(m.status())) {
				if (cannot.size() < 6) {
					Map<String, Object> row = new LinkedHashMap<>();
					row.put("calculation", m.label());
					row.put("needs", m.needs());
					cannot.add(row);
				}
			}
			else {
				can.add(m.label() + ("PARTIAL".equals(m.status()) ? " (from the known part only)" : ""));
			}
		}
		out.put("canCalculateNow", can);
		out.put("cannotCalculateYet", cannot);
		return out;
	}

	/**
	 * The Dynamic Task Prompt context of one turn, built from the database for this request only: the latest message, the
	 * authoritative record, the engine contract with what is satisfied and missing, open conflicts, the questions asked last
	 * time and the recent corrections. A model that remembers nothing has everything it needs from this.
	 */
	static Map<String, Object> turnContext(SnapshotView s, DomainConfiguration subject, LocalDate today, String latestMessage,
			List<String> previousQuestions, List<com.novaris.lifesimulator.dto.decision.DecisionInputDtos.EventView> history, int unsynchronised) {
		Map<String, Object> ctx = new LinkedHashMap<>();
		ctx.put("today", today.toString());
		ctx.put("subject", Map.of("kind", subject.name(), "label", subject.entityLabel()));
		ctx.put("latestMessage", latestMessage);
		ctx.put("decisionRecord", sheet(s));
		ctx.put("engine", engine(s));
		ctx.put("openConflicts", conflicts(s.conflicts()));
		ctx.put("previousQuestions", previousQuestions);
		List<Map<String, Object>> corrections = new ArrayList<>();
		for (var e : history) {
			if (corrections.size() >= 5) {
				break;
			}
			if ("CHANGE".equals(e.action())) {
				Map<String, Object> row = new LinkedHashMap<>();
				row.put("item", e.itemLabel());
				row.put("field", e.fieldKey());
				row.put("from", e.oldText());
				row.put("to", e.newText());
				corrections.add(row);
			}
		}
		ctx.put("recentCorrections", corrections);
		ctx.put("messagesNotUnderstoodYet", unsynchronised);
		ctx.put("supportedFields", supportedFields());
		return ctx;
	}

	/** The engine contract of the decision as the model sees it: which operation, what it needs, what is still missing. */
	static Map<String, Object> engine(SnapshotView s) {
		Map<String, Object> out = new LinkedHashMap<>();
		var r = s.readiness();
		if (r == null) {
			return out;
		}
		out.put("operation", r.contract());
		out.put("status", r.status());
		List<Map<String, Object>> required = new ArrayList<>();
		for (var in : r.required()) {
			Map<String, Object> row = new LinkedHashMap<>();
			row.put("field", in.key());
			row.put("meaning", in.why());
			row.put("satisfied", in.satisfied());
			required.add(row);
		}
		out.put("required", required);
		out.put("missing", r.missing().stream().map(m -> m.key()).toList());
		out.put("note", r.message());
		return out;
	}

	static Map<String, Object> extractionContext(SnapshotView s, DomainConfiguration subject, LocalDate today) {
		Map<String, Object> ctx = new LinkedHashMap<>();
		ctx.put("today", today.toString());
		ctx.put("subject", Map.of("kind", subject.name(), "label", subject.entityLabel()));
		ctx.put("decisionInput", sheet(s));
		ctx.put("openConflicts", conflicts(s.conflicts()));
		ctx.put("supportedFields", supportedFields());
		return ctx;
	}
}
