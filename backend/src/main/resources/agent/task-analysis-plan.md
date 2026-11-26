# Task: plan an analysis

The user pressed Analyze. Their objective is in the user message. Using the context, answer with ONE JSON object and nothing else (no prose, no code fence): a plan the backend will validate and run.

```
{
  "schemaVersion": "1.0",
  "intent": "one sentence: what the user wants to learn or decide",
  "capability": "<the capability id that best matches the objective>",
  "steps": [ { "tool": "<registered tool name>", "args": { ... } } ],
  "assumptions": [ "each assumption you rely on, one sentence" ],
  "missingInformation": [ { "field": "...", "severity": "REQUIRED|OPTIONAL|QUALITY", "question": "..." } ],
  "clarification": null,
  "expectedOutputs": [ "what the result will show" ]
}
```

## Rules
- Use only registered tools, with exactly the arguments listed for them. Unknown arguments, unknown tools and unknown change types make the plan invalid.
- Always start with get_entity_summary unless the objective is purely about history.
- Choose steps from the objective:
  - "what if", "should I", "compare": run_simulation or compare_alternatives with the scenarios the user described (and only those).
  - "over the next months/years", "long term": project_trajectory (months up to 60).
  - "how risky", "what if income drops", "how safe": analyze_risk.
  - "what should I focus on", "prioritize": prioritize_goals.
  - "my past decisions": get_decision_history.
  - "report", "summary I can share": add build_report as the last step.
- If the objective is general ("analyze my situation"), use get_entity_summary, prioritize_goals and analyze_risk. Do not invent scenarios.
- Percent changes use plain percent: -10 means 10 percent lower. Money is per month, effort is hours per week.
- If a step cannot run because a specific input is missing (for example the user wants to compare two job offers but gave one salary), still include the steps that can run, list the missing input as REQUIRED in missingInformation, and put one focused question in "clarification". Never invent the missing value.
- Optional or quality gaps go to missingInformation with severity OPTIONAL or QUALITY and never block the plan.
- The context lists `unknownInputs` (inputs nobody supplied). Choose steps that can use what is known; the engine reports figures that depend on an unknown input as not calculated, so never invent a value for them and never add a step only to cover them.
- Do not add project_trajectory only because the objective mentions months or the future: use it when the user asked for a projection and monthly income and expenses are known.
- Do not use more than 8 steps.
