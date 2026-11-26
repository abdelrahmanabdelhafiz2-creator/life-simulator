package com.novaris.lifesimulator.service.agent;

import java.util.ArrayList;
import java.util.List;

import com.novaris.lifesimulator.dto.agent.AgentDtos.ExtractionView;
import com.novaris.lifesimulator.entity.ExtractionRun;

import tools.jackson.databind.JsonNode;

/** Turns a stored extraction run into the view the API returns. */
final class ExtractionViews {

	private ExtractionViews() {
	}

	static ExtractionView of(ExtractionRun r) {
		List<String> summaries = List.of();
		List<String> rejected = List.of();
		List<String> notes = List.of();
		if (r.getResultJson() != null) {
			try {
				JsonNode n = AgentJson.MAPPER.readTree(r.getResultJson());
				summaries = strings(n.get("summaries"));
				rejected = strings(n.get("rejected"));
				notes = strings(n.get("notes"));
			}
			catch (RuntimeException ignored) {
				// the stored detail is informational; a malformed value must not hide the run state
			}
		}
		return new ExtractionView(r.getId(), r.getMessageId(), r.getStatus(), r.getAttempts(), r.getChangesApplied(), r.getConflictsOpened(),
				r.getRejectedCount(), r.getErrorCode(), r.getErrorMessage(), summaries, rejected, notes);
	}

	private static List<String> strings(JsonNode n) {
		List<String> out = new ArrayList<>();
		if (n != null && n.isArray()) {
			n.forEach(x -> out.add(x.asString()));
		}
		return List.copyOf(out);
	}
}
