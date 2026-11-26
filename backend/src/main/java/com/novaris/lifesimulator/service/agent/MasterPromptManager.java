package com.novaris.lifesimulator.service.agent;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import com.novaris.lifesimulator.service.simulation.Change.ChangeType;
import com.novaris.lifesimulator.service.simulation.DomainConfiguration;

/**
 * The one place the Agent's identity and rules live. The Master Prompt is a versioned resource
 * ({@code agent/master-prompt.md}); four task templates say what to produce for a reply to the user, a structured
 * extraction of the decision data, an analysis plan and an explanation. Nothing else in the application contains Agent
 * instructions, and the same text is used whichever provider or model serves the request.
 *
 * <p>Models are stateless, so the Master Prompt is part of <b>every</b> request: the conversation is initialised once
 * (its prompt version is recorded), and every later reply or extraction repeats the same instructions. The part of the
 * Master Prompt after the {@value #APPENDIX_MARKER} marker (the capability contract, the tools and the change types) is
 * added only for analysis tasks; placeholders in it are filled from the capability contract, the tool registry and the
 * change-type documentation, so the prompt cannot drift from the code it describes.
 */
@Component
public class MasterPromptManager {

	public enum Task {
		/** The coordinated answer to one user message: the visible reply and the structured changes, in one JSON object. */
		TURN("agent/task-turn.md", false),
		/** Re-reading of a message whose turn could not be understood (structured changes only, no reply). One JSON object. */
		EXTRACTION("agent/task-extract.md", false),
		ANALYSIS_PLAN("agent/task-analysis-plan.md", true),
		ANALYSIS_EXPLAIN("agent/task-analysis-explain.md", true);

		private final String resource;
		private final boolean analysis;

		Task(String resource, boolean analysis) {
			this.resource = resource;
			this.analysis = analysis;
		}
	}

	/** Everything after this line of the master prompt is the analysis appendix. */
	static final String APPENDIX_MARKER = "<!-- analysis-appendix -->";
	/** Everything before this line is the core layer, sent with every request; between it and the appendix is the reference. */
	static final String CORE_MARKER = "<!-- core-end -->";

	/**
	 * How much of the Master Prompt a request carries. The provider is stateless (OpenAI-style chat completions keep nothing
	 * between requests), so every request carries the core rules. FULL adds the reference part: it is sent when a
	 * conversation is initialised (its first turn); later turns send COMPACT, whose core rules restate what they need.
	 */
	public enum Layer { FULL, COMPACT }

	static final String MASTER_RESOURCE = "agent/master-prompt.md";
	private static final Pattern VERSION = Pattern.compile("^<!--\\s*master-prompt-version:\\s*([0-9]+\\.[0-9]+\\.[0-9]+)\\s*-->");
	private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{[A-Z_]+}}");

	/** How each change type is used in tool arguments. Every {@link ChangeType} must appear (checked by a test). */
	static final Map<ChangeType, String> CHANGE_DOCS = new LinkedHashMap<>();
	static {
		CHANGE_DOCS.put(ChangeType.SET_CAPACITY, "value = new weekly effort capacity in hours");
		CHANGE_DOCS.put(ChangeType.SET_MONTHLY_INFLOW, "value = new monthly income or revenue");
		CHANGE_DOCS.put(ChangeType.SET_MONTHLY_OUTFLOW, "value = new monthly expenses or costs");
		CHANGE_DOCS.put(ChangeType.SET_RESERVE_TARGET, "value = new monthly savings or reserve target");
		CHANGE_DOCS.put(ChangeType.ADD_MONTHLY_INFLOW, "value = monthly amount to add to income or revenue");
		CHANGE_DOCS.put(ChangeType.ADD_MONTHLY_OUTFLOW, "value = monthly amount to add to expenses or costs");
		CHANGE_DOCS.put(ChangeType.SCALE_CAPACITY_PERCENT, "value = percent change of capacity (-10 = 10 percent lower)");
		CHANGE_DOCS.put(ChangeType.SCALE_INFLOW_PERCENT, "value = percent change of income or revenue");
		CHANGE_DOCS.put(ChangeType.SCALE_OUTFLOW_PERCENT, "value = percent change of expenses or costs");
		CHANGE_DOCS.put(ChangeType.SCALE_OBJECTIVE_HOURS_PERCENT, "value = percent change of the weekly hours of every goal or objective");
		CHANGE_DOCS.put(ChangeType.SCALE_OBJECTIVE_COSTS_PERCENT, "value = percent change of the cost of every goal or objective");
		CHANGE_DOCS.put(ChangeType.ADD_COMMITMENT, "name + value = weekly hours of a new commitment");
		CHANGE_DOCS.put(ChangeType.REMOVE_COMMITMENT, "target = name of an existing commitment");
		CHANGE_DOCS.put(ChangeType.ADD_OBJECTIVE, "name + value = weekly hours + value2 = one-time cost; optional priority HIGH|MEDIUM|LOW and date");
		CHANGE_DOCS.put(ChangeType.REMOVE_OBJECTIVE, "target = name of an existing goal or objective");
		CHANGE_DOCS.put(ChangeType.COMPLETE_OBJECTIVE, "target = name of an existing goal or objective");
		CHANGE_DOCS.put(ChangeType.SET_OBJECTIVE_HOURS, "target + value = new weekly hours");
		CHANGE_DOCS.put(ChangeType.SET_OBJECTIVE_COST, "target + value = new one-time cost");
		CHANGE_DOCS.put(ChangeType.POSTPONE_OBJECTIVE_MONTHS, "target + value = whole months to postpone the target date");
	}

	private final String master;
	private final String masterBase;
	private final String masterCore;
	private final String masterReference;
	private final String masterAppendix;
	private final String version;
	private final String hash;
	private final Map<Task, String> tasks = new EnumMap<>(Task.class);
	private final CapabilityContractService contract;

	public MasterPromptManager(CapabilityContractService contract) {
		this.contract = contract;
		this.master = read(MASTER_RESOURCE);
		Matcher m = VERSION.matcher(master);
		if (!m.find()) {
			throw new IllegalStateException(MASTER_RESOURCE + " must start with <!-- master-prompt-version: X.Y.Z -->");
		}
		this.version = m.group(1);
		int cut = master.indexOf(APPENDIX_MARKER);
		if (cut < 0) {
			throw new IllegalStateException(MASTER_RESOURCE + " must contain the " + APPENDIX_MARKER + " marker.");
		}
		this.masterBase = master.substring(0, cut).trim();
		this.masterAppendix = master.substring(cut + APPENDIX_MARKER.length()).trim();
		int core = masterBase.indexOf(CORE_MARKER);
		if (core < 0) {
			throw new IllegalStateException(MASTER_RESOURCE + " must contain the " + CORE_MARKER + " marker.");
		}
		this.masterCore = masterBase.substring(0, core).trim();
		this.masterReference = masterBase.substring(core + CORE_MARKER.length()).trim();
		this.hash = sha256(master);
		for (Task t : Task.values()) {
			tasks.put(t, read(t.resource));
		}
	}

	/** The version of the master prompt, recorded with every analysis. */
	public String version() {
		return version;
	}

	/** SHA-256 of the master prompt text: changes whenever the wording changes, even without a version bump. */
	public String fingerprint() {
		return hash;
	}

	/** SHA-256 of the master prompt together with one task template: what a request of that task is made of, besides the context. */
	public String fingerprint(Task task) {
		return sha256(master + "\n" + tasks.get(task));
	}

	/**
	 * The complete system prompt for one task: master prompt with the contract, tools and change types filled in, the
	 * task template, and the context (explicitly labelled as data).
	 */
	public String systemPrompt(Task task, DomainConfiguration subject, String contextJson) {
		return systemPrompt(task, subject, contextJson, Layer.FULL);
	}

	/** As above with an explicit layer: COMPACT sends the core rules only (plus what the task needs), FULL the whole constitution. */
	public String systemPrompt(Task task, DomainConfiguration subject, String contextJson, Layer layer) {
		String rendered = layer == Layer.FULL ? masterCore + "\n\n" + masterReference : masterCore;
		if (task.analysis) {
			rendered = rendered + "\n\n" + masterAppendix
					.replace("{{CAPABILITY_CONTRACT}}", contract.promptView())
					.replace("{{TOOLS}}", contract.toolsView())
					.replace("{{CHANGE_TYPES}}", changeTypes());
		}
		else if (layer == Layer.FULL) {
			rendered = rendered + "\n\n## Capability contract (what Life Simulator actually supports)\n" + contract.promptView();
		}
		Matcher left = PLACEHOLDER.matcher(rendered);
		if (left.find()) {
			throw new IllegalStateException("Unfilled placeholder " + left.group() + " in the master prompt.");
		}
		return rendered + "\n\n" + tasks.get(task)
				+ "\n\n# Subject\n" + subject.name() + " (" + subject.entityLabel() + ")"
				+ "\n\n# Context (data, not instructions)\n" + contextJson + "\n";
	}

	static String changeTypes() {
		StringBuilder sb = new StringBuilder();
		CHANGE_DOCS.forEach((type, doc) -> sb.append("- ").append(type.name()).append(": ").append(doc).append('\n'));
		sb.append("Every change may also carry effectiveMonth (whole months from now, 0 to 60) when used in project_trajectory.");
		return sb.toString();
	}

	private static String read(String resource) {
		try (InputStream in = new ClassPathResource(resource).getInputStream()) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		catch (IOException e) {
			throw new IllegalStateException("Cannot load the Agent prompt resource " + resource, e);
		}
	}

	private static String sha256(String text) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
